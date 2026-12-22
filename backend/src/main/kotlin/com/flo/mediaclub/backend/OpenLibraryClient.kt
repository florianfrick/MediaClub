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
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse as JdkHttpResponse
import java.nio.charset.StandardCharsets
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
 * (`jscmd=details`) table of contents. ISBN-13 and ISBN-10 are tried first;
 * when neither yields a TOC and title/authors are available, a bounded
 * Open Library title/author search discovers other editions of the same book
 * and checks a small batch of their details. Lookup is best-effort: any
 * transport, HTTP, or parsing problem returns null so adding a book is never
 * blocked.
 */
class OpenLibraryChapterClient(
    private val transport: OpenLibraryTransport = JdkOpenLibraryTransport(),
    private val endpoint: String = DEFAULT_ENDPOINT,
    private val searchEndpoint: String = DEFAULT_SEARCH_ENDPOINT,
) : ChapterMetadataProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? =
        fetchWithFallback(isbn13, isbn10, totalPages, title = null, authors = emptyList())

    override fun fetch(
        isbn13: String?,
        isbn10: String?,
        totalPages: Int?,
        title: String?,
        authors: List<String>,
    ): ChapterMetadata? = fetchWithFallback(isbn13, isbn10, totalPages, title, authors)

    private fun fetchWithFallback(
        isbn13: String?,
        isbn10: String?,
        totalPages: Int?,
        title: String?,
        authors: List<String>,
    ): ChapterMetadata? {
        val isbns = listOfNotNull(normalizeIsbn(isbn13), normalizeIsbn(isbn10)).distinct()
        for (isbn in isbns) {
            val metadata = lookupByIsbn(isbn, totalPages)
            if (metadata != null) return metadata
        }
        return searchByTitleAndAuthors(
            title = title,
            authors = authors,
            totalPages = totalPages,
            skipIsbns = isbns.toSet(),
        )
    }

    private fun lookupByIsbn(isbn: String, totalPages: Int?): ChapterMetadata? {
        val response = getOrNull("$endpoint?bibkeys=ISBN:$isbn&format=json&jscmd=details")
            ?: return null
        val root = parseObject(response.body) ?: return null
        val details = entryFor(root, "ISBN:$isbn")
            ?.get("details")
            ?.jsonObjectOrNull()
            ?: return null
        return chapterMetadata(details, totalPages)
    }

    /**
     * Bounded fallback when direct ISBN details are missing or have no TOC.
     * One search request followed by at most two batched details requests.
     */
    private fun searchByTitleAndAuthors(
        title: String?,
        authors: List<String>,
        totalPages: Int?,
        skipIsbns: Set<String>,
    ): ChapterMetadata? {
        val cleanTitle = title?.trim().orEmpty()
        if (cleanTitle.isEmpty()) return null
        return try {
            val author = authors.asSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
            val url = buildString {
                append(searchEndpoint)
                append("?title=").append(encodeQuery(cleanTitle))
                if (author != null) append("&author=").append(encodeQuery(author))
                append("&fields=key,title,author_name,edition_key,isbn")
                append("&limit=").append(SEARCH_DOC_LIMIT)
            }
            val response = getOrNull(url) ?: return null
            val root = parseObject(response.body) ?: return null
            val docs = root["docs"]?.jsonArrayOrNull() ?: return null
            val normalizedTitle = normalizeTitle(cleanTitle)
            if (normalizedTitle.isEmpty()) return null
            val matchedDocs = docs
                .mapNotNull { it.jsonObjectOrNull() }
                .filter { doc ->
                    val docTitle = doc.stringOrNull("title") ?: return@filter false
                    normalizeTitle(docTitle) == normalizedTitle
                }
                .take(SEARCH_DOC_LIMIT)
            val candidates = candidateBibKeys(matchedDocs, skipIsbns)
            for (batch in candidates.chunked(CANDIDATE_BATCH_SIZE)) {
                val batchResponse = getOrNull(
                    "$endpoint?bibkeys=${batch.joinToString(",")}&format=json&jscmd=details",
                ) ?: return null
                val batchRoot = parseObject(batchResponse.body) ?: return null
                for (bibKey in batch) {
                    val details = entryFor(batchRoot, bibKey)
                        ?.get("details")
                        ?.jsonObjectOrNull()
                        ?: continue
                    val metadata = chapterMetadata(details, totalPages)
                    if (metadata != null) return metadata
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun candidateBibKeys(
        docs: List<JsonObject>,
        skipIsbns: Set<String>,
    ): List<String> {
        val result = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (doc in docs) {
            val editionKeys = doc["edition_key"]?.jsonArrayOrNull()
                ?.mapNotNull { it.jsonPrimitiveOrNull()?.contentOrNull?.trim() }
                ?.filter { EDITION_KEY.matches(it) }
                .orEmpty()
            val isbns = doc["isbn"]?.jsonArrayOrNull()
                ?.mapNotNull { normalizeIsbn(it.jsonPrimitiveOrNull()?.contentOrNull) }
                ?.filterNot { it in skipIsbns }
                .orEmpty()
            val max = maxOf(editionKeys.size, isbns.size)
            for (index in 0 until max) {
                if (index < editionKeys.size) {
                    val key = "OLID:${editionKeys[index]}"
                    if (seen.add(key)) result += key
                }
                if (index < isbns.size) {
                    val key = "ISBN:${isbns[index]}"
                    if (seen.add(key)) result += key
                }
                if (result.size >= SEARCH_CANDIDATE_LIMIT) return result
            }
        }
        return result
    }

    private fun chapterMetadata(details: JsonObject, totalPages: Int?): ChapterMetadata? {
        val toc = details["table_of_contents"]?.jsonArrayOrNull() ?: return null
        val entries = toc.flatMap(::parseTocEntries)
        if (entries.isEmpty()) return null
        val chapters = selectChapterEntries(entries)
        if (chapters.size < MIN_CHAPTERS) return null
        return ChapterMetadata(
            totalChapters = chapters.size,
            chapterStartPages = chapterStartPages(chapters, pageCount(details), totalPages),
        )
    }

    private fun pageCount(details: JsonObject): Int? =
        parsePageCount(details["number_of_pages"]) ?: parsePageCount(details["pagination"])

    private fun parsePageCount(element: JsonElement?): Int? {
        val primitive = element?.jsonPrimitiveOrNull() ?: return null
        primitive.intOrNull?.takeIf { it > 0 }?.let { return it }
        val text = primitive.contentOrNull?.trim().orEmpty()
        return FIRST_INT.find(text)?.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun entryFor(root: JsonObject, bibKey: String): JsonObject? {
        root[bibKey]?.jsonObjectOrNull()?.let { return it }
        return root.values
            .mapNotNull { it.jsonObjectOrNull() }
            .firstOrNull { it.stringOrNull("bib_key") == bibKey }
    }

    private fun getOrNull(url: String): MetadataHttpResponse? = try {
        transport.get(url).takeIf { it.status in 200..299 }
    } catch (e: Exception) {
        null
    }

    private fun parseObject(raw: String): JsonObject? = try {
        json.parseToJsonElement(raw) as? JsonObject
    } catch (e: Exception) {
        null
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private fun normalizeTitle(raw: String): String =
        raw.lowercase()
            .replace(TITLE_SEPARATOR, " ")
            .trim()

    private data class TocEntry(
        val title: String,
        val label: String,
        val pagenum: String,
    )

    private fun parseTocEntries(element: JsonElement): List<TocEntry> = when (element) {
        is JsonObject -> {
            val title = element.stringOrNull("title").orEmpty().trim()
            val label = element.stringOrNull("label").orEmpty().trim()
            val pagenum = element.stringOrNull("pagenum")
                ?.trim()
                .orEmpty()
                .ifEmpty { element.stringOrNull("page")?.trim().orEmpty() }
            when {
                title.isBlank() && label.isBlank() -> emptyList()
                pagenum.isBlank() && MULTI_CHAPTER_SEPARATOR.containsMatchIn(title) -> {
                    title.split(MULTI_CHAPTER_SEPARATOR).mapNotNull { part ->
                        part.trim().takeIf { it.isNotEmpty() }?.let { TocEntry(it, "", "") }
                    }
                }
                else -> listOf(TocEntry(title, label, pagenum))
            }
        }
        is JsonPrimitive -> {
            val raw = element.contentOrNull.orEmpty().trim()
            if (raw.isEmpty()) emptyList() else listOf(TocEntry(title = raw, label = "", pagenum = ""))
        }
        else -> emptyList()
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

    companion object {
        const val DEFAULT_ENDPOINT = "https://openlibrary.org/api/books"
        const val DEFAULT_SEARCH_ENDPOINT = "https://openlibrary.org/search.json"

        private const val SEARCH_DOC_LIMIT = 3
        private const val SEARCH_CANDIDATE_LIMIT = 40
        private const val CANDIDATE_BATCH_SIZE = 20
        private const val MIN_CHAPTERS = 2

        private val EXPLICIT_CHAPTER = Regex(
            """(?i)(?:^|[^a-z])(?:chapter|chap\.?|ch\.?)\s*(?:\d+|[ivxlcdm]+)\b""",
        )
        private val LEADING_NUMBER = Regex("""^\s*\d+\s*(?:[.):\-]|\s)\s*\S""")
        private val NUMERIC_LABEL = Regex("""^\d+$""")
        private val FIRST_INT = Regex("""\d+""")
        private val EDITION_KEY = Regex("""^OL\d+M$""")
        private val TITLE_SEPARATOR = Regex("""[^a-z0-9]+""")
        private val MULTI_CHAPTER_SEPARATOR = Regex("""\s+(?:--|—|–)\s+""")
    }
}
