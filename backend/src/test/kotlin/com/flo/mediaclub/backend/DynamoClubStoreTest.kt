package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import software.amazon.awssdk.services.dynamodb.model.QueryResponse
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.time.Instant

class DynamoClubStoreTest {
    private val tableName = "MediaClub"
    private val start = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `loadClub skips legacy manual rows and uses consistent reads`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            bookRow("test", "legacy-book", mediaId = null) + mapOf(
                "title" to s("Legacy Manual"),
                "author" to s("Someone"),
                "totalPages" to n(200),
            ),
        )
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1", totalChapters = 24))
        fake.putRaw(mediaRow("hardcover:1", title = "Dune"))
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!

        assertEquals(listOf("book-hardcover-1"), records.books.map { it.id })
        val book = records.books.single()
        assertEquals("Dune", book.title)
        assertEquals(listOf("Frank Herbert"), book.authors)
        assertEquals(412, book.totalPages)
        assertEquals(24, book.totalChapters)
        assertEquals(75600, book.audioSeconds)
        assertEquals("https://example.com/dune.jpg", book.coverUrl)
        assertEquals(1965, book.releaseYear)
        assertTrue(fake.queries.isNotEmpty())
        assertTrue(fake.queries.all { it.consistentRead() == true })
        assertTrue(fake.batchRequests.isNotEmpty())
        assertTrue(
            fake.batchRequests.all { request ->
                request.requestItems().values.all { it.consistentRead() == true }
            },
        )
    }

    @Test
    fun `loadClub fails clearly when a book references missing media`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-9", mediaId = "hardcover:9"))
        val store = DynamoClubStore(fake.client, tableName)

        val error = assertThrows(IllegalStateException::class.java) {
            store.loadClub("test")
        }

        assertTrue(error.message.orEmpty().contains("missing media"))
        assertTrue(error.message.orEmpty().contains("hardcover:9"))
    }

    @Test
    fun `loadClub fails clearly on malformed stored rows`() {
        val badMedia = FakeDynamoClient()
        badMedia.putRaw(clubRow("test"))
        badMedia.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        badMedia.putRaw(mediaRow("hardcover:1").filterKeys { it != "title" })
        val mediaError = assertThrows(IllegalStateException::class.java) {
            DynamoClubStore(badMedia.client, tableName).loadClub("test")
        }
        assertTrue(mediaError.message.orEmpty().contains("Malformed MEDIA row"))
        assertTrue(mediaError.message.orEmpty().contains("title"))

        val badBook = FakeDynamoClient()
        badBook.putRaw(clubRow("test"))
        badBook.putRaw(
            bookRow(
                "test",
                "book-hardcover-1",
                mediaId = "hardcover:1",
                lastActivityAt = "not-a-timestamp",
            ),
        )
        badBook.putRaw(mediaRow("hardcover:1"))
        val bookError = assertThrows(IllegalStateException::class.java) {
            DynamoClubStore(badBook.client, tableName).loadClub("test")
        }
        assertTrue(bookError.message.orEmpty().contains("Malformed BOOK row"))
        assertTrue(bookError.message.orEmpty().contains("lastActivityAt"))
    }

    @Test
    fun `putMediaIfAbsent resolves a conditional conflict to the canonical existing row`() {
        val fake = FakeDynamoClient()
        fake.putRaw(mediaRow("hardcover:1", title = "Existing Title"))
        val store = DynamoClubStore(fake.client, tableName)
        val incoming = MediaRecord(
            provider = MediaRecord.PROVIDER_HARDCOVER,
            providerId = "1",
            title = "Racing Title",
            authors = listOf("Other Author"),
            totalPages = 1,
            audioSeconds = null,
            coverUrl = null,
            releaseYear = null,
            fetchedAt = start.plusSeconds(60),
        )

        val stored = store.putMediaIfAbsent(incoming)

        assertEquals("Existing Title", stored.title)
        assertEquals("hardcover:1", stored.mediaId)
        assertEquals(1, fake.conditionalFailures)
        assertTrue(fake.getRequests.single().consistentRead() == true)
        val persisted = fake.items.values.single { it["PK"]?.s() == "MEDIA#hardcover:1" }
        assertEquals("Existing Title", persisted["title"]?.s())

        val book = BookItemRecord(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            totalChapters = 10,
            activity = ItemActivity(lastActivityAt = start),
            createdAt = start,
        )
        assertTrue(store.addBook("test", book))
        assertFalse(store.addBook("test", book))
    }

    @Test
    fun `loadClub retries unprocessed batch read keys instead of dropping books`() {
        val fake = FakeDynamoClient()
        fake.unprocessedFirstBatch = true
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!

        assertEquals(listOf("book-hardcover-1"), records.books.map { it.id })
        assertEquals(2, fake.batchRequests.size)
        assertTrue(
            fake.batchRequests.all { request ->
                request.requestItems().values.all { it.consistentRead() == true }
            },
        )
    }

    private fun clubRow(clubId: String): Map<String, AttributeValue> = mapOf(
        "PK" to s("CLUB#$clubId"),
        "SK" to s("META"),
        "entity" to s("CLUB"),
        "clubId" to s(clubId),
        "name" to s("Test Club"),
        "privacy" to s("PRIVATE"),
    )

    private fun bookRow(
        clubId: String,
        bookId: String,
        mediaId: String?,
        totalChapters: Int? = null,
        lastActivityAt: String = start.toString(),
        createdAt: String = start.toString(),
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s("CLUB#$clubId"))
        put("SK", s("BOOK#$bookId"))
        put("entity", s("BOOK"))
        put("bookId", s(bookId))
        mediaId?.let { put("mediaId", s(it)) }
        totalChapters?.let { put("totalChapters", n(it)) }
        put("lastActivityAt", s(lastActivityAt))
        put("windowDays", n(30))
        put("createdAt", s(createdAt))
    }

    private fun mediaRow(
        mediaId: String,
        title: String = "Dune",
    ): Map<String, AttributeValue> = mapOf(
        "PK" to s("MEDIA#$mediaId"),
        "SK" to s("META"),
        "entity" to s("MEDIA"),
        "mediaId" to s(mediaId),
        "provider" to s(MediaRecord.PROVIDER_HARDCOVER),
        "providerId" to s(mediaId.substringAfter(':')),
        "title" to s(title),
        "authors" to AttributeValue.builder().l(listOf(s("Frank Herbert"))).build(),
        "totalPages" to n(412),
        "audioSeconds" to n(75600),
        "coverUrl" to s("https://example.com/dune.jpg"),
        "releaseYear" to n(1965),
        "fetchedAt" to s(start.toString()),
    )

    private fun s(value: String): AttributeValue = AttributeValue.builder().s(value).build()

    private fun n(value: Int): AttributeValue = AttributeValue.builder().n(value.toString()).build()

    private class FakeDynamoClient {
        val items = linkedMapOf<String, MutableMap<String, AttributeValue>>()
        val queries = mutableListOf<QueryRequest>()
        val batchRequests = mutableListOf<BatchGetItemRequest>()
        val getRequests = mutableListOf<GetItemRequest>()
        var unprocessedFirstBatch = false
        var conditionalFailures = 0

        fun putRaw(item: Map<String, AttributeValue>) {
            items[keyOf(item)] = item.toMutableMap()
        }

        val client: DynamoDbClient = Proxy.newProxyInstance(
            DynamoDbClient::class.java.classLoader,
            arrayOf(DynamoDbClient::class.java),
            InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "query" -> handleQuery(args!![0] as QueryRequest)
                    "putItem" -> handlePut(args!![0] as PutItemRequest)
                    "getItem" -> handleGet(args!![0] as GetItemRequest)
                    "batchGetItem" -> handleBatchGet(args!![0] as BatchGetItemRequest)
                    "serviceName" -> "dynamodb"
                    "close" -> null
                    "toString" -> "FakeDynamoClient"
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    else -> throw UnsupportedOperationException(
                        "Unexpected DynamoDbClient method: ${method.name}",
                    )
                }
            },
        ) as DynamoDbClient

        private fun handleQuery(request: QueryRequest): QueryResponse {
            queries += request
            val pk = request.expressionAttributeValues()[":pk"]?.s()
            val matched = items.values
                .filter { it["PK"]?.s() == pk }
                .map { it.toMap() }
            return QueryResponse.builder()
                .items(matched)
                .count(matched.size)
                .build()
        }

        private fun handlePut(request: PutItemRequest): PutItemResponse {
            val key = keyOf(request.item())
            if (request.conditionExpression()?.contains("attribute_not_exists") == true &&
                key in items
            ) {
                conditionalFailures += 1
                throw ConditionalCheckFailedException.builder()
                    .message("The conditional request failed")
                    .build()
            }
            items[key] = request.item().toMutableMap()
            return PutItemResponse.builder().build()
        }

        private fun handleGet(request: GetItemRequest): GetItemResponse {
            getRequests += request
            val found = items[keyOf(request.key())]
            return GetItemResponse.builder()
                .item(found?.toMap() ?: emptyMap())
                .build()
        }

        private fun handleBatchGet(request: BatchGetItemRequest): BatchGetItemResponse {
            batchRequests += request
            val table = request.requestItems().keys.single()
            val keys = request.requestItems().getValue(table).keys()
            if (unprocessedFirstBatch) {
                unprocessedFirstBatch = false
                return BatchGetItemResponse.builder()
                    .responses(emptyMap())
                    .unprocessedKeys(
                        mapOf(
                            table to KeysAndAttributes.builder()
                                .keys(keys)
                                .consistentRead(true)
                                .build(),
                        ),
                    )
                    .build()
            }
            val found = keys.mapNotNull { key -> items[keyOf(key)]?.toMap() }
            return BatchGetItemResponse.builder()
                .responses(mapOf(table to found))
                .unprocessedKeys(emptyMap())
                .build()
        }

        private fun keyOf(item: Map<String, AttributeValue>): String =
            "${item["PK"]?.s().orEmpty()}|${item["SK"]?.s().orEmpty()}"
    }
}
