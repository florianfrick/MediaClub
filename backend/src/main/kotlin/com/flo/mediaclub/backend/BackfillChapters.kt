package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import kotlin.system.exitProcess

internal data class ChapterBackfillSummary(
    val bookMediaScanned: Int,
    val updated: Int,
    val unchanged: Int,
)

/**
 * Offline maintenance pass over the shared catalogue. Books missing chapter
 * metadata are re-checked against Hardcover (for ISBNs) and Open Library, and
 * the shared MEDIA row is updated only when chapter data is found. Existing
 * rows are never deleted or rewritten from failures.
 */
internal fun backfillChapterMetadata(
    store: ClubStore,
    bookMetadataProvider: BookMetadataProvider,
    chapterMetadataProvider: ChapterMetadataProvider,
    pauseMillis: Long = 0,
    log: (String) -> Unit = {},
): ChapterBackfillSummary {
    val catalogue = store.loadAllMedia().filter {
        it.provider == MediaRecord.PROVIDER_HARDCOVER && it.mediaType == MediaType.BOOK
    }
    var updated = 0
    var unchanged = 0
    for (media in catalogue) {
        if (media.totalChapters != null) {
            unchanged += 1
            continue
        }
        val metadata = try {
            bookMetadataProvider.fetchBook(media.providerId)
        } catch (e: Exception) {
            log("skip ${media.mediaId}: Hardcover unavailable (${e.message})")
            unchanged += 1
            if (pauseMillis > 0) Thread.sleep(pauseMillis)
            continue
        }
        if (metadata == null) {
            log("skip ${media.mediaId}: book not found")
            unchanged += 1
            if (pauseMillis > 0) Thread.sleep(pauseMillis)
            continue
        }
        val chapterMetadata = try {
            chapterMetadataProvider.fetch(
                isbn13 = metadata.isbn13,
                isbn10 = metadata.isbn10,
                totalPages = media.totalPages,
                title = metadata.title,
                authors = metadata.authors,
            )
        } catch (e: Exception) {
            log("skip ${media.mediaId}: chapter lookup failed (${e.message})")
            null
        }
        if (pauseMillis > 0) Thread.sleep(pauseMillis)
        val resolvedTotal = media.totalChapters ?: chapterMetadata?.totalChapters
        if (resolvedTotal == null) {
            log("unchanged ${media.mediaId}: no chapter metadata found")
            unchanged += 1
            continue
        }
        val resolvedStarts = chapterMetadata?.chapterStartPages
            ?.takeIf { it.isNotEmpty() && it.size == resolvedTotal }
            .orEmpty()
        val candidate = media.copy(
            totalChapters = resolvedTotal,
            chapterStartPages = resolvedStarts,
        )
        if (candidate == media) {
            log("unchanged ${media.mediaId}")
            unchanged += 1
            continue
        }
        store.replaceMedia(candidate)
        updated += 1
        log(
            "updated ${media.mediaId} (${media.title}): " +
                "$resolvedTotal chapters, ${resolvedStarts.size} start pages",
        )
    }
    return ChapterBackfillSummary(
        bookMediaScanned = catalogue.size,
        updated = updated,
        unchanged = unchanged,
    )
}

/**
 * Explicit dev/maintenance entry point:
 * `.\gradlew.bat :backend:backfillChapters` (local) or with `DEV_SEED_TARGET=aws`
 * for the deployed table. Uses `HARDCOVER_API_TOKEN` from the environment or
 * repo `.env`; `BACKFILL_DELAY_MS` controls pacing between provider calls.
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
    val token = LocalDevEnv.hardcoverToken()
    if (token.isNullOrBlank()) {
        System.err.println("HARDCOVER_API_TOKEN is required for chapter backfill")
        exitProcess(1)
    }
    val client = DynamoSetup.createClient(config)
    try {
        if (target == SeedTarget.LOCAL) {
            DynamoSetup.ensureTable(client, config.tableName)
        }
        val summary = backfillChapterMetadata(
            store = DynamoClubStore(client, config.tableName),
            bookMetadataProvider = HardcoverClient(tokenProvider = { token }),
            chapterMetadataProvider = OpenLibraryChapterClient(),
            pauseMillis = pauseMillis,
            log = { println(it) },
        )
        val targetLabel = config.dynamoEndpoint ?: "AWS region ${config.region}"
        println(
            "Chapter backfill complete for ${config.tableName} at $targetLabel: " +
                "books=${summary.bookMediaScanned}, updated=${summary.updated}, " +
                "unchanged=${summary.unchanged}",
        )
    } catch (e: Exception) {
        System.err.println("Chapter backfill failed: ${e.message}")
        exitProcess(1)
    } finally {
        client.close()
    }
}
