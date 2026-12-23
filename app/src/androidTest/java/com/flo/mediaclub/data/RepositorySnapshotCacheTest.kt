package com.flo.mediaclub.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RepositorySnapshotCacheTest {
    private class InMemorySnapshotCache : SnapshotCache {
        val entries = mutableMapOf<String, String>()

        override fun read(ownerId: String, key: String): String? = entries[entry(ownerId, key)]

        override fun write(ownerId: String, key: String, json: String) {
            entries[entry(ownerId, key)] = json
        }

        override fun remove(ownerId: String, key: String) {
            entries.remove(entry(ownerId, key))
        }

        override fun clear() {
            entries.clear()
        }

        private fun entry(ownerId: String, key: String): String = "$ownerId|$key"
    }

    @Test
    fun club_library_shows_cached_snapshot_before_revalidating_and_replaces_cache() {
        val cache = InMemorySnapshotCache()
        val cached = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Cached Club")
        cache.write("dev:alex", "library:club-1", cached)
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                }
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings") ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            try {
                assertEquals("Cached Club", repository.club.name)
                assertEquals(listOf("book-hardcover-101", "movie-tmdb-550"), repository.books.map { it.id })
                assertEquals("alex", repository.currentMemberId)
                assertEquals(3, repository.questions.size)
                waitUntil("revalidation request reaches server") {
                    server.requests.any { it.path == "/clubs/club-1/library" }
                }
                // Still showing the cached snapshot while the revalidation request is pending.
                assertEquals("Cached Club", repository.club.name)
            } finally {
                release.countDown()
            }
            waitUntil("revalidated snapshot replaces cached data") {
                repository.club.name == "Smoke Club"
            }
            assertNull(repository.errorMessage)
            assertEquals(
                ApiContractFixtures.LIBRARY_JSON,
                cache.read("dev:alex", "library:club-1"),
            )
            waitUntil("meetings still load after the library") { repository.meetings.isNotEmpty() }
        }
    }

    @Test
    fun club_library_cache_is_scoped_to_the_signed_in_owner() {
        val cache = InMemorySnapshotCache()
        cache.write(
            "dev:sam",
            "library:club-1",
            ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Sam's Club"),
        )
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings") ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            assertTrue(repository.club.name != "Sam's Club")
            waitUntil("alex's own snapshot is cached") {
                cache.read("dev:alex", "library:club-1") == ApiContractFixtures.LIBRARY_JSON
            }
            assertTrue(
                cache.read("dev:sam", "library:club-1").orEmpty().contains("Sam's Club"),
            )
            waitUntil("library data loads") { repository.books.size == 2 }
        }
    }

    @Test
    fun corrupt_cached_library_is_removed_and_ignored() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "library:club-1", "{not-json")
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(503, """{"error":"Service unavailable"}""")
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            assertTrue(repository.books.isEmpty())
            assertNull(cache.read("dev:alex", "library:club-1"))
            waitUntil("refresh error surfaces") {
                repository.errorMessage == "Service unavailable"
            }
        }
    }

    @Test
    fun forbidden_or_missing_club_revalidation_drops_cached_library() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "library:club-1", ApiContractFixtures.LIBRARY_JSON)
        TestHttpServer {
            TestResponse(403, """{"error":"Not a member"}""")
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            assertEquals("Smoke Club", repository.club.name)
            waitUntil("revoked access error surfaces") {
                repository.errorMessage == "Not a member"
            }
            assertNull(cache.read("dev:alex", "library:club-1"))
        }
    }

    @Test
    fun library_mutations_write_through_the_returned_snapshot_to_cache() {
        val cache = InMemorySnapshotCache()
        val mutated = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Mutated Club")
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings") ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "PUT" && request.path == "/clubs/club-1/books/book-hardcover-101/hidden" ->
                    TestResponse(200, mutated)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial snapshot loads") {
                repository.books.size == 2 &&
                    cache.read("dev:alex", "library:club-1") == ApiContractFixtures.LIBRARY_JSON
            }
            val done = CountDownLatch(1)
            repository.setHidden("book-hardcover-101", true) { done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            waitUntil("mutated snapshot applied") { repository.club.name == "Mutated Club" }
            assertEquals(mutated, cache.read("dev:alex", "library:club-1"))
        }
    }

    @Test
    fun clubs_list_uses_cached_snapshot_before_revalidating_and_caches_create() {
        val cache = InMemorySnapshotCache()
        val cached = ApiContractFixtures.CLUBS_JSON.replace("Smoke Club", "Cached Club")
        cache.write("dev:alex", "clubs", cached)
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/clubs" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.CLUBS_JSON)
                }
                "POST" to "/clubs" -> TestResponse(201, ApiContractFixtures.CREATED_CLUB_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubsRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            try {
                assertEquals(listOf("Cached Club", "Second Club"), repository.clubs.map { it.name })
            } finally {
                release.countDown()
            }
            waitUntil("revalidated club list replaces cached data") {
                repository.clubs.map { it.name } == listOf("Smoke Club", "Second Club")
            }
            assertEquals(
                ApiContractFixtures.CLUBS_JSON,
                cache.read("dev:alex", "clubs"),
            )

            val created = awaitCallback { callback ->
                repository.createClub("New Club", "PUBLIC", callback)
            }
            assertEquals("My Club", created.getOrThrow().name)
            val cachedAfterCreate = JSONObject(cache.read("dev:alex", "clubs")!!)
                .getJSONArray("clubs")
            assertEquals(
                setOf("club-created", "club-1", "club-2"),
                (0 until cachedAfterCreate.length())
                    .map { cachedAfterCreate.getJSONObject(it).getString("id") }
                    .toSet(),
            )
        }
    }

    private fun <T> awaitCallback(
        timeoutSeconds: Long = 5,
        block: (((Result<T>) -> Unit)) -> Unit,
    ): Result<T> {
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        block { value ->
            result = value
            latch.countDown()
        }
        assertTrue("callback timed out", latch.await(timeoutSeconds, TimeUnit.SECONDS))
        return result ?: throw AssertionError("callback completed without a result")
    }

    private fun waitUntil(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for: $description")
    }
}
