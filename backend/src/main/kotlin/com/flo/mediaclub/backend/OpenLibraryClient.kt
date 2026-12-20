package com.flo.mediaclub.backend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse as JdkHttpResponse
import java.time.Duration
import kotlin.math.roundToInt

/** Minimal GET boundary so Open Library chapter normalization is unit-testable. */
fun interface OpenLibraryTransport {
    fun get(url: String): MetadataHttpResponse
}

class JdkOpenLibraryTransport : OpenLibraryTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .build()

    override fun get(url: String): MetadataHttpResponse {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(6))
            .header("User-Agent", "mediaclub-backend")
            .GET()
            .build()
        val response: JdkHttpResponse<String> = try {
            client.send(request, JdkHttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            throw MetadataUnavailableException("Open Library is unavailable", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw MetadataUnavailableException("Open Library request was interrupted", e)
        }
        return MetadataHttpResponse(response.statusCode(), response.body())
    }
}

/**
 * Free, tokenless chapter lookup using Open Library's Books API
 * (`jscmd=details`) table of contents. Lookup is best-effort: any transport,
 * HTTP, or parsing problem returns null so adding a book is never blocked.
 */
class OpenLibraryChapterClient(
    private val transport: OpenLibraryTransport = JdkOpenLibraryTransport(),
    private val endpoint: String = DEFAULT_ENDPOINT,
) : ChapterMetadataProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? {
        val isbn = normalizeIsbn(isbn13) ?: normalizeIsbn(isbn10) ?: return null
        val response = try {
            transport.get("$endpoint?bibkeys=ISBN:$isbn&format=json&jscmd=details")
        } catch (e: Exception) {
            return null
        }
        if (response.status !in 200..299) return null
        val root = try {
            json.parseToJsonElement(response.body) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return null
        val details = root["ISBN:$isbn"]
            ?.jsonObjectOrNull()
            ?.get("details")
            ?.jsonObjectOrNull()
            ?: return null
        val toc = details["table_of_contents"]?.jsonArrayOrNull() ?: return null
        val entries = toc.mapNotNull(::parseTocEntry)
        if (entries.isEmpty()) return null
        val chapters = selectChapterEntries(entries)
        if (chapters.isEmpty()) return null
        val sourcePageCount = details.intOrNull("number_of_pages")
            ?: details.stringOrNull("number_of_pages")?.trim()?.toIntOrNull()
        return ChapterMetadata(
            totalChapters = chapters.size,
            chapterStartPages = chapterStartPages(chapters, sourcePageCount, totalPages),
        )
    }

    private data class TocEntry(
        val title: String,
        val label: String,
        val pagenum: String,
    )

    private fun parseTocEntry(element: JsonElement): TocEntry? = when (element) {
        is JsonObject -> {
            val title = element.stringOrNull("title").orEmpty().trim()
            val label = element.stringOrNull("label").orEmpty().trim()
            val pagenum = element.stringOrNull("pagenum").orEmpty().trim()
            if (title.isBlank() && label.isBlank()) null else TocEntry(title, label, pagenum)
        }
        is JsonPrimitive -> {
            val raw = element.contentOrNull.orEmpty().trim()
            if (raw.isEmpty()) null else TocEntry(title = raw, label = "", pagenum = "")
        }
        else -> null
    }

    /**
     * Prefer explicit "Chapter N" entries when present; otherwise numbered
     * leading labels/titles when at least two look like chapter items; else
     * treat every nonblank TOC entry as a chapter/section.
     */
    private fun selectChapterEntries(entries: List<TocEntry>): List<TocEntry> {
        if (entries.isEmpty()) return emptyList()
        val explicit = entries.filter { entry ->
            EXPLICIT_CHAPTER.containsMatchIn(entry.title) ||
                EXPLICIT_CHAPTER.containsMatchIn(entry.label)
        }
        if (explicit.isNotEmpty()) return explicit

        val numbered = entries.filter { entry ->
            LEADING_NUMBER.containsMatchIn(entry.title) ||
                (NUMERIC_LABEL.matches(entry.label) && entry.title.isNotBlank())
        }
        if (numbered.size >= 2) return numbered
        return entries
    }

    private fun chapterStartPages(
        chapters: List<TocEntry>,
        sourcePageCount: Int?,
        targetPageCount: Int?,
    ): List<Int> {
        val starts = chapters.map { parsePageStart(it) ?: return emptyList() }
        if (starts.any { it <= 0 }) return emptyList()
        if (starts.zipWithNext().any { (first, second) -> first >= second }) return emptyList()
        if (targetPageCount == null || targetPageCount <= 0) return starts
        val scaled = if (sourcePageCount != null && sourcePageCount > 0 && sourcePageCount != targetPageCount) {
            starts.map { start ->
                ((start.toDouble() * targetPageCount) / sourcePageCount)
                    .roundToInt()
                    .coerceIn(1, targetPageCount)
            }
        } else {
            starts
        }
        if (scaled.any { it !in 1..targetPageCount }) return emptyList()
        if (scaled.zipWithNext().any { (first, second) -> first >= second }) return emptyList()
        return scaled
    }

    private fun parsePageStart(entry: TocEntry): Int? {
        val fromPageField = FIRST_INT.find(entry.pagenum)?.value?.toIntOrNull()
        if (fromPageField != null && fromPageField > 0) return fromPageField
        // Some Open Library editions put the page number in `title` and the
        // section name in `label` (for example "BOOK I Dune" / "1").
        val titleIsNumeric = NUMERIC_LABEL.matches(entry.title)
        val labelHasLetters = entry.label.any { it.isLetter() }
        if (titleIsNumeric && labelHasLetters) {
            return entry.title.toIntOrNull()?.takeIf { it > 0 }
        }
        return null
    }

    private fun normalizeIsbn(raw: String?): String? {
        val normalized = raw.orEmpty()
            .trim()
            .filter { it.isDigit() || it == 'X' || it == 'x' }
            .uppercase()
        return normalized.takeIf { it.length == 13 || it.length == 10 }
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

    private fun JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

    private fun JsonObject.stringOrNull(name: String): String? =
        this[name]?.jsonPrimitiveOrNull()?.contentOrNull

    private fun JsonObject.intOrNull(name: String): Int? =
        this[name]?.jsonPrimitiveOrNull()?.intOrNull

    companion object {
        const val DEFAULT_ENDPOINT = "https://openlibrary.org/api/books"

        private val EXPLICIT_CHAPTER = Regex(
            """(?i)(?:^|[^a-z])(?:chapter|chap\.?|ch\.?)\s*(?:\d+|[ivxlcdm]+)\b""",
        )
        private val LEADING_NUMBER = Regex("""^\s*\d+\s*(?:[.):\-]|\s)\s*\S""")
        private val NUMERIC_LABEL = Regex("""^\d+$""")
        private val FIRST_INT = Regex("""\d+""")
    }
}
