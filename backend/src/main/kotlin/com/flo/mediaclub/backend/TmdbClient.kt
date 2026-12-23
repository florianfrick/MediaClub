package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse as JdkHttpResponse
import java.time.Duration

/** Minimal HTTP boundary so TMDB mapping is unit-testable without network access. */
fun interface TmdbTransport {
    fun get(url: String, headers: Map<String, String>): MetadataHttpResponse
}

class JdkTmdbTransport : TmdbTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    override fun get(url: String, headers: Map<String, String>): MetadataHttpResponse {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(8))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .GET()
            .build()
        val response: JdkHttpResponse<String> = try {
            client.send(request, JdkHttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            throw MetadataUnavailableException("TMDB is unavailable", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw MetadataUnavailableException("TMDB request was interrupted", e)
        }
        return MetadataHttpResponse(response.statusCode(), response.body())
    }
}

/**
 * Server-side TMDB v3 client using the Read Access Token as a Bearer token.
 * The token is supplied per call by [tokenProvider] and is never included in
 * errors or responses. Mirrors [HardcoverClient] error mapping.
 */
class TmdbClient(
    private val tokenProvider: () -> String?,
    private val transport: TmdbTransport = JdkTmdbTransport(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val imageBaseUrl: String = DEFAULT_IMAGE_BASE_URL,
) : MovieTvMetadataProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> {
        require(mediaType != MediaType.BOOK) { "TMDB only supports movies and TV shows" }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val path = "search/${tmdbPath(mediaType)}?query=$encoded&include_adult=false&language=en-US&page=1"
        val response = request(path)
        if (response.status !in 200..299) throw MetadataUpstreamException("TMDB request failed")
        val root = parseObject(response.body, "search")
        val results = root["results"]?.jsonArrayOrNull() ?: return emptyList()
        return results.mapNotNull { element ->
            element.jsonObjectOrNull()?.let { item ->
                val id = item.intOrNull("id")?.toString()?.takeIf { it != "0" } ?: return@let null
                parseItem(item, mediaType, id)
            }
        }
    }

    override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? {
        require(mediaType != MediaType.BOOK) { "TMDB only supports movies and TV shows" }
        val id = runCatching { MediaTypes.normalizeProviderId(mediaType, providerId) }.getOrNull()
            ?: return null
        val response = request("${tmdbPath(mediaType)}/$id?language=en-US")
        if (response.status == 404) return null
        if (response.status !in 200..299) throw MetadataUpstreamException("TMDB request failed")
        val root = parseObject(response.body, "details")
        return parseItem(root, mediaType, id)
            ?: throw MetadataUpstreamException("TMDB returned a title without a name")
    }

    private fun parseItem(item: JsonObject, mediaType: MediaType, id: String): MovieTvMetadata? {
        val titleField = if (mediaType == MediaType.MOVIE) "title" else "name"
        val dateField = if (mediaType == MediaType.MOVIE) "release_date" else "first_air_date"
        val title = item.stringOrNull(titleField)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val posterPath = item.stringOrNull("poster_path")?.trim()?.takeIf { it.isNotEmpty() }
        val coverUrl = posterPath?.let { path ->
            if (path.startsWith("http://") || path.startsWith("https://")) {
                path
            } else {
                "$imageBaseUrl/$POSTER_SIZE/${path.trimStart('/')}"
            }
        }
        val releaseYear = item.stringOrNull(dateField)?.trim()?.take(4)?.toIntOrNull()
        val seasonEpisodeCounts = if (mediaType == MediaType.TV) {
            item["seasons"]?.jsonArrayOrNull()
                ?.mapNotNull { season ->
                    val obj = season.jsonObjectOrNull() ?: return@mapNotNull null
                    val number = obj.intOrNull("season_number") ?: return@mapNotNull null
                    val count = obj.intOrNull("episode_count") ?: return@mapNotNull null
                    if (number > 0 && count > 0) number to count else null
                }
                ?.sortedBy { it.first }
                ?.map { it.second }
                ?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val totalSeasons = if (mediaType == MediaType.TV) {
            item.intOrNull("number_of_seasons")?.takeIf { it > 0 }
                ?: seasonEpisodeCounts?.size
        } else {
            null
        }
        val totalEpisodes = if (mediaType == MediaType.TV) {
            item.intOrNull("number_of_episodes")?.takeIf { it > 0 }
                ?: seasonEpisodeCounts?.sum()
        } else {
            null
        }
        val genres = Genres.normalize(
            item["genres"]?.jsonArrayOrNull()
                ?.mapNotNull { genre ->
                    genre.jsonObjectOrNull()?.stringOrNull("name")
                }
                .orEmpty(),
        )
        val providerRating = MetadataRatings.normalize(
            value = item.doubleOrNull("vote_average"),
            count = item.intOrNull("vote_count"),
            maxValue = 10.0,
        )
        return MovieTvMetadata(
            provider = MediaTypes.provider(mediaType),
            providerId = id,
            mediaType = mediaType,
            title = title,
            overview = item.stringOrNull("overview")?.trim()?.takeIf { it.isNotEmpty() },
            coverUrl = coverUrl,
            releaseYear = releaseYear,
            totalSeasons = totalSeasons,
            totalEpisodes = totalEpisodes,
            seasonEpisodeCounts = seasonEpisodeCounts,
            genres = genres,
            providerRatingTenths = providerRating?.tenths,
            providerRatingCount = providerRating?.count,
        )
    }

    private fun request(path: String): MetadataHttpResponse {
        val token = tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw MetadataUnavailableException("TMDB metadata is not configured")
        val response = transport.get(
            url = "$baseUrl/$path",
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to "application/json",
                "User-Agent" to "mediaclub-backend",
            ),
        )
        when {
            response.status == 429 || response.status >= 500 ->
                throw MetadataUnavailableException("TMDB is busy; try again")
            response.status == 401 || response.status == 403 ->
                throw MetadataUpstreamException("TMDB rejected the API credentials")
        }
        return response
    }

    private fun parseObject(body: String, label: String): JsonObject = try {
        json.parseToJsonElement(body).jsonObject
    } catch (e: Exception) {
        throw MetadataUpstreamException("TMDB returned an invalid $label response", e)
    }

    private fun tmdbPath(mediaType: MediaType): String = when (mediaType) {
        MediaType.MOVIE -> "movie"
        MediaType.TV -> "tv"
        MediaType.BOOK -> throw IllegalArgumentException("TMDB only supports movies and TV shows")
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.themoviedb.org/3"
        const val DEFAULT_IMAGE_BASE_URL = "https://image.tmdb.org/t/p"
        const val POSTER_SIZE = "w500"
    }
}

/**
 * Deployed TMDB token source: reads the SSM SecureString parameter named by
 * TMDB_API_TOKEN_PARAMETER on first use and caches it in the Lambda process.
 */
class SsmTmdbToken(
    private val parameterName: String?,
    private val region: String,
    private val clientFactory: () -> SsmClient = {
        SsmClient.builder().region(Region.of(region)).build()
    },
) : () -> String? {
    @Volatile
    private var cached: String? = null
    private val lock = Any()
    private val client by lazy { clientFactory() }

    override fun invoke(): String? {
        cached?.let { return it }
        val name = parameterName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(lock) {
            cached?.let { return it }
            val value = try {
                client.getParameter(
                    GetParameterRequest.builder()
                        .name(name)
                        .withDecryption(true)
                        .build(),
                ).parameter()?.value()
            } catch (e: Exception) {
                throw MetadataUnavailableException("Could not load the TMDB API token", e)
            }
            if (value.isNullOrBlank()) {
                throw MetadataUnavailableException("TMDB API token parameter is empty")
            }
            cached = value
            return value
        }
    }
}

private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

private fun JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonObject.stringOrNull(name: String): String? = this[name]?.jsonPrimitiveOrNull()?.contentOrNull

private fun JsonObject.intOrNull(name: String): Int? = this[name]?.jsonPrimitiveOrNull()?.intOrNull

private fun JsonObject.doubleOrNull(name: String): Double? =
    this[name]?.jsonPrimitiveOrNull()?.doubleOrNull
