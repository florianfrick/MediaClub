package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import kotlin.system.exitProcess

internal data class GenreBackfillSummary(
    val mediaScanned: Int,
    val updated: Int,
    val unchanged: Int,
)

/**
 * Offline maintenance pass over the shared catalogue. Existing rows with
 * missing genres are re-fetched from their metadata provider, and legacy
 * over-cap rows are normalized in place. Existing rows are never deleted or
 * rewritten from provider failures.
 */
internal fun backfillGenres(
    store: ClubStore,
    bookMetadataProvider: BookMetadataProvider,
    movieTvMetadataProvider: MovieTvMetadataProvider,
    pauseMillis: Long = 0,
    log: (String) -> Unit = {},
): GenreBackfillSummary {
    val catalogue = store.loadAllMedia()
    var updated = 0
    var unchanged = 0
    for (media in catalogue) {
        val normalizedExisting = Genres.normalize(media.genres)
        val resolved = if (normalizedExisting.isNotEmpty()) {
            normalizedExisting
        } else {
            val fetched = try {
                when {
                    media.provider == MediaRecord.PROVIDER_HARDCOVER &&
                        media.mediaType == MediaType.BOOK ->
                        bookMetadataProvider.fetchBook(media.providerId)?.genres
                    media.mediaType != MediaType.BOOK &&
                        media.provider == MediaTypes.provider(media.mediaType) ->
                        movieTvMetadataProvider.fetch(media.mediaType, media.providerId)?.genres
                    else -> null
                }
            } catch (e: Exception) {
                log("skip ${media.mediaId}: metadata provider unavailable (${e.message})")
                unchanged += 1
                if (pauseMillis > 0) Thread.sleep(pauseMillis)
                continue
            }
            if (pauseMillis > 0) Thread.sleep(pauseMillis)
            Genres.normalize(fetched.orEmpty())
        }
        if (resolved == media.genres) {
            log("unchanged ${media.mediaId}")
            unchanged += 1
            continue
        }
        if (resolved.isEmpty()) {
            log("unchanged ${media.mediaId}: no genres found")
            unchanged += 1
            continue
        }
        store.replaceMedia(media.copy(genres = resolved))
        updated += 1
        log("updated ${media.mediaId} (${media.title}): ${resolved.joinToString(", ")}")
    }
    return GenreBackfillSummary(
        mediaScanned = catalogue.size,
        updated = updated,
        unchanged = unchanged,
    )
}

/**
 * Explicit dev/maintenance entry point:
 * `.\gradlew.bat :backend:backfillGenres` (local) or with `DEV_SEED_TARGET=aws`
 * for the deployed table. Uses `HARDCOVER_API_TOKEN` and `TMDB_API_TOKEN` from
 * the environment or repo `.env`; `BACKFILL_DELAY_MS` controls pacing between
 * provider calls.
 */
fun main() {
    val env = System.getenv()
    val target = try {
        parseSeedTarget(env["DEV_SEED_TARGET"])
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(1)
    }
    val config = BackendConfig.fromEnv(env, localDefaults = target == SeedTarget.LOCAL)
    val pauseMillis = env["BACKFILL_DELAY_MS"]?.trim()?.toLongOrNull()?.coerceAtLeast(0) ?: 250L
    val hardcoverToken = LocalDevEnv.hardcoverToken()
    val tmdbToken = LocalDevEnv.tmdbToken()
    if (hardcoverToken.isNullOrBlank() || tmdbToken.isNullOrBlank()) {
        System.err.println(
            "HARDCOVER_API_TOKEN and TMDB_API_TOKEN are required for genre backfill",
        )
        exitProcess(1)
    }
    val client = DynamoSetup.createClient(config)
    try {
        if (target == SeedTarget.LOCAL) {
            DynamoSetup.ensureTable(client, config.tableName)
        }
        val summary = backfillGenres(
            store = DynamoClubStore(client, config.tableName),
            bookMetadataProvider = HardcoverClient(tokenProvider = { hardcoverToken }),
            movieTvMetadataProvider = TmdbClient(tokenProvider = { tmdbToken }),
            pauseMillis = pauseMillis,
            log = { println(it) },
        )
        val targetLabel = config.dynamoEndpoint ?: "AWS region ${config.region}"
        println(
            "Genre backfill complete for ${config.tableName} at $targetLabel: " +
                "media=${summary.mediaScanned}, updated=${summary.updated}, " +
                "unchanged=${summary.unchanged}",
        )
    } catch (e: Exception) {
        System.err.println("Genre backfill failed: ${e.message}")
        exitProcess(1)
    } finally {
        client.close()
    }
}
