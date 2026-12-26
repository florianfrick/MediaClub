package com.flo.mediaclub.backend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse as JdkHttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

data class MetadataHttpResponse(val status: Int, val body: String)

/** Minimal HTTP boundary so Hardcover mapping is unit-testable without network access. */
fun interface HardcoverTransport {
    fun post(url: String, headers: Map<String, String>, body: String): MetadataHttpResponse
}

class JdkHardcoverTransport : HardcoverTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    override fun post(url: String, headers: Map<String, String>, body: String): MetadataHttpResponse {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response: JdkHttpResponse<String> = try {
            client.send(request, JdkHttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            throw MetadataUnavailableException("Hardcover is unavailable", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw MetadataUnavailableException("Hardcover request was interrupted", e)
        }
        return MetadataHttpResponse(response.statusCode(), response.body())
    }
}

/**
 * Server-side Hardcover GraphQL client. The API token is supplied per call by
 * [tokenProvider] and is never included in errors or responses.
 */
class HardcoverClient(
    private val tokenProvider: () -> String?,
    private val transport: HardcoverTransport = JdkHardcoverTransport(),
    private val endpoint: String = DEFAULT_ENDPOINT,
) : BookMetadataProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override fun search(query: String): List<BookMetadata> {
        val data = execute(
            query = SEARCH_QUERY,
            variables = buildJsonObject {
                put("query", query)
                put("perPage", SEARCH_LIMIT)
            },
        )
        val resultsElement = data["search"]?.jsonObjectOrNull()?.get("results")
        val results = when (resultsElement) {
            is JsonObject -> resultsElement
            is JsonPrimitive -> {
                val raw = resultsElement.contentOrNull ?: return emptyList()
                try {
                    json.parseToJsonElement(raw).jsonObjectOrNull()
                } catch (e: Exception) {
                    throw MetadataUpstreamException("Hardcover returned an invalid search response", e)
                }
            }
            else -> null
        } ?: return emptyList()
        val hits = results["hits"]?.jsonArrayOrNull() ?: return emptyList()
        return hits.mapNotNull { hit ->
            hit.jsonObjectOrNull()?.get("document")?.jsonObjectOrNull()?.let(::parseSearchDocument)
        }
    }

    override fun fetchBook(providerId: String): BookMetadata? {
        val numericId = providerId.toIntOrNull() ?: return null
        val data = execute(
            query = BOOK_BY_ID_QUERY,
            variables = buildJsonObject { put("id", numericId) },
        )
        val books = data["books"]?.jsonArrayOrNull() ?: return null
        val book = books.firstOrNull()?.jsonObjectOrNull() ?: return null
        val title = book.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw MetadataUpstreamException("Hardcover returned a book without a title")

        val contributions = book["contributions"]?.jsonArrayOrNull().orEmpty()
        val authors = contributions.mapNotNull { contribution ->
            contribution.jsonObjectOrNull()
                ?.get("author")?.jsonObjectOrNull()
                ?.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()

        val defaultPhysical = book["default_physical_edition"]?.jsonObjectOrNull()
        val defaultAudio = book["default_audio_edition"]?.jsonObjectOrNull()
        val image = book["image"]?.jsonObjectOrNull()
        val releaseDate = book.stringOrNull("release_date")
        val genres = Genres.normalize(
            book["cached_tags"]?.jsonObjectOrNull()
                ?.get("Genre")?.jsonArrayOrNull()
                ?.mapNotNull { tag ->
                    tag.jsonObjectOrNull()?.stringOrNull("tag")
                }
                .orEmpty(),
        )
        val providerRating = MetadataRatings.normalize(
            value = book.doubleOrNull("rating"),
            count = book.intOrNull("ratings_count"),
            maxValue = 5.0,
        )

        return BookMetadata(
            provider = MediaRecord.PROVIDER_HARDCOVER,
            providerId = numericId.toString(),
            title = title,
            authors = authors,
            totalPages = book.intOrNull("pages") ?: defaultPhysical?.intOrNull("pages"),
            audioSeconds = defaultAudio?.intOrNull("audio_seconds") ?: book.intOrNull("audio_seconds"),
            coverUrl = image?.stringOrNull("url")?.trim()?.takeIf { it.isNotEmpty() },
            releaseYear = releaseDate?.take(4)?.toIntOrNull(),
            description = book.stringOrNull("description")?.trim()?.takeIf { it.isNotEmpty() },
            genres = genres,
            providerRatingTenths = providerRating?.tenths,
            providerRatingCount = providerRating?.count,
            isbn13 = defaultPhysical?.stringOrNull("isbn_13")?.trim()?.takeIf { it.isNotEmpty() },
            isbn10 = defaultPhysical?.stringOrNull("isbn_10")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun parseSearchDocument(document: JsonObject): BookMetadata? {
        val id = document.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = document.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val authors = document["author_names"]?.jsonArrayOrNull()
            ?.mapNotNull { it.jsonPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            ?.distinct()
            .orEmpty()
        val image = document["image"]?.jsonObjectOrNull()
        val genres = Genres.normalize(
            document["genres"]?.jsonArrayOrNull()
                ?.mapNotNull { genre ->
                    genre.jsonPrimitiveOrNull()?.contentOrNull
                }
                .orEmpty(),
        )
        val providerRating = MetadataRatings.normalize(
            value = document.doubleOrNull("rating"),
            count = document.intOrNull("ratings_count"),
            maxValue = 5.0,
        )
        return BookMetadata(
            provider = MediaRecord.PROVIDER_HARDCOVER,
            providerId = id,
            title = title,
            authors = authors,
            totalPages = document.intOrNull("pages"),
            audioSeconds = document.intOrNull("audio_seconds"),
            coverUrl = image?.stringOrNull("url")?.trim()?.takeIf { it.isNotEmpty() },
            releaseYear = document.intOrNull("release_year"),
            description = document.stringOrNull("description")?.trim()?.takeIf { it.isNotEmpty() },
            genres = genres,
            providerRatingTenths = providerRating?.tenths,
            providerRatingCount = providerRating?.count,
        )
    }

    private fun execute(query: String, variables: JsonObject): JsonObject {
        val token = tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw MetadataUnavailableException("Hardcover metadata is not configured")
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString()
        val response = transport.post(
            url = endpoint,
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "User-Agent" to "mediaclub-backend",
            ),
            body = payload,
        )
        when {
            response.status == 429 || response.status >= 500 ->
                throw MetadataUnavailableException("Hardcover is busy; try again")
            response.status == 401 || response.status == 403 ->
                throw MetadataUpstreamException("Hardcover rejected the API credentials")
            response.status !in 200..299 ->
                throw MetadataUpstreamException("Hardcover request failed")
        }
        val root = try {
            json.parseToJsonElement(response.body).jsonObject
        } catch (e: Exception) {
            throw MetadataUpstreamException("Hardcover returned an invalid response", e)
        }
        if (root.containsKey("errors")) {
            throw MetadataUpstreamException("Hardcover returned an error")
        }
        return root["data"]?.jsonObjectOrNull()
            ?: throw MetadataUpstreamException("Hardcover returned an invalid response")
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://api.hardcover.app/v1/graphql"
        private const val SEARCH_LIMIT = 10

        private const val SEARCH_QUERY = """
            query SearchBooks(${'$'}query: String!, ${'$'}perPage: Int!) {
              search(query: ${'$'}query, query_type: "Book", per_page: ${'$'}perPage, page: 1) {
                results
              }
            }
        """

        private const val BOOK_BY_ID_QUERY = """
            query BookById(${'$'}id: Int!) {
              books(where: {id: {_eq: ${'$'}id}}, limit: 1) {
                id
                title
                description
                cached_tags
                pages
                audio_seconds
                release_date
                rating
                ratings_count
                image { url }
                contributions(where: {contributor_role: {slug: {_eq: "author"}}}) {
                  author { name }
                }
                default_physical_edition { pages isbn_13 isbn_10 }
                default_audio_edition { audio_seconds }
              }
            }
        """
    }
}

/**
 * Deployed token source: reads the SSM SecureString parameter named by
 * HARDCOVER_API_TOKEN_PARAMETER on first use and caches it in the Lambda process.
 */
class SsmHardcoverToken(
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
                throw MetadataUnavailableException("Could not load the Hardcover API token", e)
            }
            if (value.isNullOrBlank()) {
                throw MetadataUnavailableException("Hardcover API token parameter is empty")
            }
            cached = value
            return value
        }
    }
}

/** Local dev only: reads HARDCOVER_API_TOKEN from the environment or repo `.env`. */
object LocalDevEnv {
    private const val REPO_MARKER = "settings.gradle.kts"

    /**
     * Finds the repository root from a possibly nested working directory
     * (for example `backend/` when Gradle launches the local server).
     */
    fun findRepoRoot(start: Path = Path.of("").toAbsolutePath()): Path? {
        var current: Path? = start.toAbsolutePath().normalize()
        while (current != null) {
            if (Files.isRegularFile(current.resolve(REPO_MARKER)) &&
                Files.isDirectory(current.resolve("backend"))
            ) {
                return current
            }
            current = current.parent
        }
        return null
    }

    /**
     * Anchors `.env` at the repository root. It never walks into an unrelated
     * parent directory outside this repository; without a marker it uses the
     * supplied working directory itself.
     */
    fun defaultDotEnvPath(start: Path = Path.of("").toAbsolutePath()): Path {
        val absolute = start.toAbsolutePath().normalize()
        val directory = if (Files.isDirectory(absolute)) absolute else absolute.parent ?: absolute
        val root = findRepoRoot(directory) ?: directory
        return root.resolve(".env")
    }

    fun readDotEnv(path: Path = defaultDotEnvPath()): Map<String, String> {
        if (!Files.isRegularFile(path)) return emptyMap()
        return try {
            Files.readAllLines(path)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val separator = line.indexOf('=')
                    if (separator <= 0) return@mapNotNull null
                    val key = line.substring(0, separator).trim()
                    val rawValue = line.substring(separator + 1).trim()
                    val value = rawValue
                        .removeSurrounding("\"")
                        .removeSurrounding("'")
                    key to value
                }
                .toMap()
        } catch (e: IOException) {
            emptyMap()
        }
    }

    fun hardcoverToken(
        env: Map<String, String> = System.getenv(),
        dotEnv: Map<String, String> = readDotEnv(),
    ): String? = env["HARDCOVER_API_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: dotEnv["HARDCOVER_API_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() }

    fun tmdbToken(
        env: Map<String, String> = System.getenv(),
        dotEnv: Map<String, String> = readDotEnv(),
    ): String? = env["TMDB_API_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: dotEnv["TMDB_API_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() }
}

private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

private fun JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonObject.stringOrNull(name: String): String? = this[name]?.jsonPrimitiveOrNull()?.contentOrNull

private fun JsonObject.intOrNull(name: String): Int? = this[name]?.jsonPrimitiveOrNull()?.intOrNull

private fun JsonObject.doubleOrNull(name: String): Double? =
    this[name]?.jsonPrimitiveOrNull()?.doubleOrNull
