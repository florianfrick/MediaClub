package com.flo.mediaclub.data

import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.ProposalKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RepositorySnapshotCacheTest {
    private class InMemorySnapshotCache : SnapshotCache {
        val entries = mutableMapOf<String, String>()
        private var generationCounter = 0L

        override val generation: Long
            get() = generationCounter

        override fun read(ownerId: String, key: String): String? = entries[entry(ownerId, key)]

        override fun write(ownerId: String, key: String, json: String) {
            entries[entry(ownerId, key)] = json
        }

        override fun remove(ownerId: String, key: String) {
            entries.remove(entry(ownerId, key))
        }

        override fun removePrefix(ownerId: String, prefix: String) {
            val keyPrefix = "$ownerId|$prefix"
            entries.keys
                .filter { it.startsWith(keyPrefix) }
                .forEach { entries.remove(it) }
        }

        override fun clear() {
            generationCounter++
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
        cache.write("dev:alex", "clubs", ApiContractFixtures.CLUBS_JSON)
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
                ApiContractFixtures.MEETINGS_JSON,
            ),
        )
        cache.write("dev:alex", "proposals:club-1", ApiContractFixtures.PROPOSALS_JSON)
        cache.write("dev:alex", "joinRequests:club-1", """{"requests":[]}""")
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
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            assertNull(cache.read("dev:alex", "meetingsRange:club-1"))
            assertNull(cache.read("dev:alex", "proposals:club-1"))
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            assertTrue(repository.books.isEmpty())
            assertEquals("", repository.club.name)
            val cachedClubs = JSONObject(cache.read("dev:alex", "clubs")!!).getJSONArray("clubs")
            assertEquals(
                listOf("club-2"),
                (0 until cachedClubs.length()).map { cachedClubs.getJSONObject(it).getString("id") },
            )
        }
    }

    @Test
    fun meetings_404_after_library_success_keeps_cached_library() {
        val cache = InMemorySnapshotCache()
        val cached = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Cached Club")
        cache.write("dev:alex", "library:club-1", cached)
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
                ApiContractFixtures.MEETINGS_JSON,
            ),
        )
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings") ->
                    TestResponse(404, """{"error":"meetings missing"}""")
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("library refreshes") { repository.club.name == "Smoke Club" }
            waitUntil("meetings error surfaces") {
                repository.errorMessage == "meetings missing"
            }
            assertEquals(
                ApiContractFixtures.LIBRARY_JSON,
                cache.read("dev:alex", "library:club-1"),
            )
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            assertNull(cache.read("dev:alex", "meetingsRange:club-1"))
            assertEquals(2, repository.books.size)
        }
    }

    @Test
    fun pending_refresh_does_not_overwrite_newer_mutation() {
        val cache = InMemorySnapshotCache()
        val cached = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Cached Club")
        cache.write("dev:alex", "library:club-1", cached)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        val mutated = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Mutated Club")
        TestHttpServer(concurrentConnections = true) { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" -> {
                    refreshStarted.countDown()
                    releaseRefresh.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                }
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings") ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "PUT" &&
                    request.path == "/clubs/club-1/books/book-hardcover-101/hidden" ->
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
            try {
                assertEquals("Cached Club", repository.club.name)
                assertTrue("initial refresh started", refreshStarted.await(5, TimeUnit.SECONDS))
                val result = awaitCallback { callback ->
                    repository.setHidden("book-hardcover-101", true, callback)
                }
                assertTrue(result.isSuccess)
                waitUntil("mutation applied") { repository.club.name == "Mutated Club" }
                assertEquals(mutated, cache.read("dev:alex", "library:club-1"))
            } finally {
                releaseRefresh.countDown()
            }
            waitUntil("refresh completes") { !repository.isLoading }
            assertEquals("Mutated Club", repository.club.name)
            assertEquals(mutated, cache.read("dev:alex", "library:club-1"))
        }
    }

    @Test
    fun club_metadata_updates_rewrite_cached_club() {
        val cache = InMemorySnapshotCache()
        val privateLibrary = ApiContractFixtures.LIBRARY_JSON.replace(
            "\"privacy\":\"PUBLIC\"",
            "\"privacy\":\"PRIVATE\"",
        )
        val privateClubs = ApiContractFixtures.CLUBS_JSON.replace(
            "{\"id\":\"club-1\",\"name\":\"Smoke Club\",\"privacy\":\"PUBLIC\"}",
            "{\"id\":\"club-1\",\"name\":\"Smoke Club\",\"privacy\":\"PRIVATE\"}",
        )
        val updatedClub = """{"id":"club-1","name":"Smoke Club","privacy":"PUBLIC","ownerId":"maya","permissions":{"deleteItem":"DIRECT","deleteQuestion":"OFF","deleteSeries":"PROPOSE","kickMember":"PROPOSE","revokeMemberData":"PROPOSE","deleteClub":"PROPOSE","linkPermission":"INVITE"}}"""
        cache.write("dev:alex", "library:club-1", privateLibrary)
        cache.write("dev:alex", "clubs", privateClubs)
        cache.write("dev:alex", "joinRequests:club-1", """{"requests":[]}""")
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/clubs/club-1/library" -> TestResponse(200, privateLibrary)
                "GET" to "/clubs/club-1/meetings" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                "PUT" to "/clubs/club-1/privacy" -> TestResponse(200, updatedClub)
                "PUT" to "/clubs/club-1/permissions" -> TestResponse(200, updatedClub)
                "PUT" to "/clubs/club-1/owner" -> TestResponse(200, updatedClub)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/library" } && !repository.isLoading
            }
            assertTrue(awaitCallback { repository.setClubPrivacy("PUBLIC", it) }.isSuccess)
            assertTrue(awaitCallback { repository.setClubPermissions(com.flo.mediaclub.domain.ClubPermissions(), it) }.isSuccess)
            assertTrue(awaitCallback { repository.transferOwnership("maya", it) }.isSuccess)
            val cachedLibraryClub = JSONObject(cache.read("dev:alex", "library:club-1")!!)
                .getJSONObject("club")
            assertEquals("PUBLIC", cachedLibraryClub.getString("privacy"))
            assertEquals("maya", cachedLibraryClub.getString("ownerId"))
            assertEquals(
                "INVITE",
                cachedLibraryClub.getJSONObject("permissions").getString("linkPermission"),
            )
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            assertTrue(repository.joinRequests.isEmpty())
            val cachedClubs = JSONObject(cache.read("dev:alex", "clubs")!!).getJSONArray("clubs")
            val cachedClub = (0 until cachedClubs.length())
                .map { cachedClubs.getJSONObject(it) }
                .first { it.getString("id") == "club-1" }
            assertEquals("PUBLIC", cachedClub.getString("privacy"))
            assertEquals("maya", cachedClub.getString("ownerId"))
        }
    }

    @Test
    fun leaving_club_removes_it_from_cached_clubs_list() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "clubs", ApiContractFixtures.CLUBS_JSON)
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        cache.write("dev:alex", "proposals:club-1", ApiContractFixtures.PROPOSALS_JSON)
        cache.write("dev:alex", "joinRequests:club-1", """{"requests":[]}""")
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/clubs/club-1/library" -> TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                "GET" to "/clubs/club-1/meetings" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                "POST" to "/clubs/club-1/leave" -> TestResponse(200, "{}")
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/library" } && !repository.isLoading
            }
            assertTrue(awaitCallback { repository.leaveClub(null, it) }.isSuccess)
            assertNull(cache.read("dev:alex", "library:club-1"))
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            assertNull(cache.read("dev:alex", "proposals:club-1"))
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            val cachedClubs = JSONObject(cache.read("dev:alex", "clubs")!!).getJSONArray("clubs")
            assertEquals(
                listOf("club-2"),
                (0 until cachedClubs.length()).map { cachedClubs.getJSONObject(it).getString("id") },
            )
        }
    }

    @Test
    fun deleting_club_removes_cached_library_and_clubs_entry() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "library:club-1", ApiContractFixtures.LIBRARY_JSON)
        cache.write("dev:alex", "clubs", ApiContractFixtures.CLUBS_JSON)
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        cache.write("dev:alex", "joinRequests:club-1", """{"requests":[]}""")
        val deletedClubProposals = """{"members":[{"id":"alex","name":"Alex"}],"currentMemberId":"alex","proposals":[{"id":"p-delete","kind":"DELETE_CLUB","bookId":null,"questionId":null,"targetId":null,"outcome":"APPROVED","decidedBy":"alex","createdBy":"alex","createdAt":"2026-03-01T18:00:00Z","updatedAt":"2026-03-01T18:00:00Z"}]}"""
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/clubs/club-1/library" -> TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                "GET" to "/clubs/club-1/meetings" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                "POST" to "/clubs/club-1/proposals" -> TestResponse(201, deletedClubProposals)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/library" } && !repository.isLoading
            }
            assertTrue(
                awaitCallback { repository.createProposal(ProposalKind.DELETE_CLUB, onResult = it) }
                    .isSuccess,
            )
            assertTrue(repository.clubDeleted)
            assertNull(cache.read("dev:alex", "library:club-1"))
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            assertNull(cache.read("dev:alex", "proposals:club-1"))
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            val cachedClubs = JSONObject(cache.read("dev:alex", "clubs")!!).getJSONArray("clubs")
            assertEquals(
                listOf("club-2"),
                (0 until cachedClubs.length()).map { cachedClubs.getJSONObject(it).getString("id") },
            )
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

    @Test
    fun club_meetings_cache_shows_before_revalidating_and_updates_cache() {
        val cache = InMemorySnapshotCache()
        val cachedMeetings = ApiContractFixtures.MEETINGS_JSON.replace(
            "\"startsAt\":\"2026-04-01T18:00:00Z\"",
            "\"startsAt\":\"2027-04-01T18:00:00Z\"",
        )
        cache.write("dev:alex", "meetings:club-1", cachedMeetings)
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                }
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
                assertEquals(
                    Instant.parse("2027-04-01T18:00:00Z"),
                    repository.meetings.first().startsAt,
                )
                waitUntil("meetings revalidation reaches server") {
                    server.requests.any { it.path == "/clubs/club-1/meetings" }
                }
                assertEquals(
                    Instant.parse("2027-04-01T18:00:00Z"),
                    repository.meetings.first().startsAt,
                )
            } finally {
                release.countDown()
            }
            waitUntil("revalidated meetings replace cached data") {
                repository.meetings.first().startsAt == Instant.parse("2026-04-01T18:00:00Z")
            }
            assertEquals(ApiContractFixtures.MEETINGS_JSON, cache.read("dev:alex", "meetings:club-1"))
        }
    }

    @Test
    fun club_calendar_range_cache_requires_matching_bounds_and_updates_cache() {
        val cache = InMemorySnapshotCache()
        val from = Instant.parse("2026-04-01T00:00:00Z")
        val to = Instant.parse("2026-05-01T00:00:00Z")
        val cachedMeetings = ApiContractFixtures.MEETINGS_JSON.replace(
            "\"startsAt\":\"2026-04-01T18:00:00Z\"",
            "\"startsAt\":\"2027-04-01T18:00:00Z\"",
        )
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(from, to, cachedMeetings),
        )
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings?") -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                }
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                repository.meetings.firstOrNull()?.startsAt == Instant.parse("2026-04-01T18:00:00Z") &&
                    !repository.isLoading
            }
            try {
                repository.loadCalendar(from, to)
                assertEquals(
                    Instant.parse("2027-04-01T18:00:00Z"),
                    repository.meetings.first().startsAt,
                )
                waitUntil("range request reaches server") {
                    server.requests.any {
                        it.path == "/clubs/club-1/meetings" +
                            "?from=2026-04-01T00%3A00%3A00Z&to=2026-05-01T00%3A00%3A00Z"
                    }
                }
                assertEquals(
                    Instant.parse("2027-04-01T18:00:00Z"),
                    repository.meetings.first().startsAt,
                )
            } finally {
                release.countDown()
            }
            waitUntil("revalidated range replaces cached data") {
                repository.meetings.first().startsAt == Instant.parse("2026-04-01T18:00:00Z")
            }
            val cachedRange = parseMeetingsRangeCache(cache.read("dev:alex", "meetingsRange:club-1")!!)
            assertEquals(from, cachedRange.from)
            assertEquals(to, cachedRange.to)
            assertEquals(ApiContractFixtures.MEETINGS_JSON, cachedRange.payload)
        }
    }

    @Test
    fun club_calendar_range_cache_is_ignored_for_different_bounds() {
        val cache = InMemorySnapshotCache()
        val from = Instant.parse("2026-04-01T00:00:00Z")
        val to = Instant.parse("2026-05-01T00:00:00Z")
        val cachedMeetings = ApiContractFixtures.MEETINGS_JSON.replace(
            "\"startsAt\":\"2026-04-01T18:00:00Z\"",
            "\"startsAt\":\"2027-04-01T18:00:00Z\"",
        )
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(from, to, cachedMeetings),
        )
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings?") ->
                    TestResponse(503, """{"error":"Service unavailable"}""")
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                repository.meetings.firstOrNull()?.startsAt == Instant.parse("2026-04-01T18:00:00Z") &&
                    !repository.isLoading
            }
            repository.loadCalendar(from.plusSeconds(60), to)
            waitUntil("range error surfaces") {
                repository.errorMessage == "Service unavailable"
            }
            assertEquals(
                Instant.parse("2026-04-01T18:00:00Z"),
                repository.meetings.first().startsAt,
            )
        }
    }

    @Test
    fun club_proposals_cache_loads_before_revalidation_and_mutations_write_through() {
        val cache = InMemorySnapshotCache()
        val cachedProposals = ApiContractFixtures.PROPOSALS_JSON.replace(
            "\"id\":\"proposal-1\"",
            "\"id\":\"proposal-cached\"",
        )
        cache.write("dev:alex", "proposals:club-1", cachedProposals)
        val rejected = JSONObject(ApiContractFixtures.PROPOSALS_JSON).apply {
            getJSONArray("proposals")
                .getJSONObject(0)
                .put("outcome", "REJECTED")
                .put("decidedBy", "alex")
        }.toString()
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/proposals" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.PROPOSALS_JSON)
                }
                request.method == "POST" && request.path == "/clubs/club-1/proposals/proposal-1/reject" ->
                    TestResponse(200, rejected)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            try {
                repository.loadProposals()
                assertEquals("proposal-cached", repository.proposals.first().id)
                waitUntil("proposals revalidation reaches server") {
                    server.requests.any { it.path == "/clubs/club-1/proposals" }
                }
                assertEquals("proposal-cached", repository.proposals.first().id)
            } finally {
                release.countDown()
            }
            waitUntil("revalidated proposals replace cached data") {
                repository.proposals.first().id == "proposal-1"
            }
            assertEquals(
                ApiContractFixtures.PROPOSALS_JSON,
                cache.read("dev:alex", "proposals:club-1"),
            )
            assertTrue(
                awaitCallback { repository.rejectProposal("proposal-1", it) }.isSuccess,
            )
            waitUntil("rejected proposal cached") {
                cache.read("dev:alex", "proposals:club-1") == rejected
            }
            assertEquals("REJECTED", repository.proposals.first().outcome.name)
        }
    }

    @Test
    fun club_join_requests_cache_loads_before_revalidation_and_writes_through() {
        val cache = InMemorySnapshotCache()
        val cachedRequest = """{"requests":[{"userId":"cached-zoe","name":"Cached Zoe","requestedAt":"2026-03-01T18:00:00Z"}]}"""
        val serverRequest = """{"requests":[{"userId":"zoe","name":"Zoe","requestedAt":"2026-03-01T18:00:00Z"}]}"""
        cache.write("dev:alex", "joinRequests:club-1", cachedRequest)
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/join-requests" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, serverRequest)
                }
                request.method == "POST" &&
                    request.path == "/clubs/club-1/join-requests/zoe/reject" ->
                    TestResponse(200, """{"requests":[]}""")
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            try {
                repository.loadJoinRequests()
                assertEquals("cached-zoe", repository.joinRequests.single().userId)
                waitUntil("join requests revalidation reaches server") {
                    server.requests.any { it.path == "/clubs/club-1/join-requests" }
                }
                assertEquals("cached-zoe", repository.joinRequests.single().userId)
            } finally {
                release.countDown()
            }
            waitUntil("revalidated join requests replace cached data") {
                repository.joinRequests.single().userId == "zoe"
            }
            assertEquals(serverRequest, cache.read("dev:alex", "joinRequests:club-1"))
            assertTrue(
                awaitCallback { repository.rejectJoinRequest("zoe", it) }.isSuccess,
            )
            waitUntil("cleared join requests cached") {
                cache.read("dev:alex", "joinRequests:club-1") == """{"requests":[]}"""
            }
            assertTrue(repository.joinRequests.isEmpty())
        }
    }

    @Test
    fun join_requests_403_drops_cached_requests() {
        val cache = InMemorySnapshotCache()
        cache.write(
            "dev:alex",
            "joinRequests:club-1",
            """{"requests":[{"userId":"zoe","name":"Zoe","requestedAt":"2026-03-01T18:00:00Z"}]}""",
        )
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/join-requests" ->
                    TestResponse(403, """{"error":"Only the owner can see join requests"}""")
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            repository.loadJoinRequests()
            waitUntil("join request error surfaces") {
                repository.errorMessage == "Only the owner can see join requests"
            }
            assertTrue(repository.joinRequests.isEmpty())
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
        }
    }

    @Test
    fun personal_library_cache_shows_before_revalidating_and_mutations_write_through() {
        val cache = InMemorySnapshotCache()
        val cachedLibrary = ApiContractFixtures.PERSONAL_LIBRARY_JSON.replace(
            "\"title\":\"Dune\"",
            "\"title\":\"Cached Dune\"",
        )
        cache.write("dev:alex", "personalLibrary", cachedLibrary)
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/me/library" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                }
                "POST" to "/me/clear" ->
                    TestResponse(200, ApiContractFixtures.EMPTY_PERSONAL_LIBRARY_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpPersonalLibraryRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            try {
                assertEquals("Cached Dune", repository.items.single().title)
                waitUntil("personal library revalidation reaches server") {
                    server.requests.any { it.path == "/me/library" }
                }
                assertEquals("Cached Dune", repository.items.single().title)
            } finally {
                release.countDown()
            }
            waitUntil("revalidated personal library replaces cache") {
                repository.items.singleOrNull()?.title == "Dune"
            }
            assertEquals(
                ApiContractFixtures.PERSONAL_LIBRARY_JSON,
                cache.read("dev:alex", "personalLibrary"),
            )
            assertTrue(
                awaitCallback { repository.clearAll(DataScope.PERSONAL, it) }.isSuccess,
            )
            waitUntil("cleared personal library cached") {
                cache.read("dev:alex", "personalLibrary") ==
                    ApiContractFixtures.EMPTY_PERSONAL_LIBRARY_JSON
            }
            assertTrue(repository.items.isEmpty())
        }
    }

    @Test
    fun notifications_and_preferences_cache_show_immediately_and_write_through() {
        val cache = InMemorySnapshotCache()
        val cachedNotifications = ApiContractFixtures.NOTIFICATIONS_JSON.replace(
            "Smoke Club",
            "Cached Club",
        )
        cache.write("dev:alex", "notifications", cachedNotifications)
        cache.write("dev:alex", "notificationPreferences", """{"enabledKinds":["COMPLETED"]}""")
        val release = CountDownLatch(1)
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/notifications" -> {
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.NOTIFICATIONS_JSON)
                }
                "PUT" to "/notifications/notification-1/read" ->
                    TestResponse(200, ApiContractFixtures.READ_NOTIFICATION_JSON)
                "GET" to "/notifications/preferences" ->
                    TestResponse(200, ApiContractFixtures.PREFERENCES_JSON)
                "PUT" to "/notifications/preferences" ->
                    TestResponse(200, ApiContractFixtures.UPDATED_PREFERENCES_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpNotificationsRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            assertEquals("Cached Club", repository.notifications.single().clubName)
            assertTrue(repository.preferencesLoaded)
            assertEquals(setOf(NotificationKind.COMPLETED), repository.preferences.enabledKinds)
            repository.refresh()
            try {
                waitUntil("notifications revalidation reaches server") {
                    server.requests.any { it.path == "/notifications" }
                }
                assertEquals("Cached Club", repository.notifications.single().clubName)
            } finally {
                release.countDown()
            }
            waitUntil("revalidated notifications replace cache") {
                repository.notifications.single().clubName == "Smoke Club"
            }
            assertEquals(
                ApiContractFixtures.NOTIFICATIONS_JSON,
                cache.read("dev:alex", "notifications"),
            )
            repository.markRead("notification-1")
            waitUntil("read notification cached") {
                cache.read("dev:alex", "notifications") ==
                    ApiContractFixtures.READ_NOTIFICATION_JSON
            }
            assertTrue(repository.notifications.single().read)
            repository.refreshPreferences()
            waitUntil("preferences revalidate") {
                repository.preferences.enabledKinds ==
                    setOf(NotificationKind.COMPLETED, NotificationKind.MEETING_SCHEDULED) &&
                    cache.read("dev:alex", "notificationPreferences") ==
                    ApiContractFixtures.PREFERENCES_JSON
            }
            repository.setNotificationKindEnabled(NotificationKind.MEMBER_JOINED, true)
            waitUntil("updated preferences cached") {
                cache.read("dev:alex", "notificationPreferences") ==
                    ApiContractFixtures.UPDATED_PREFERENCES_JSON
            }
            assertTrue(NotificationKind.MEMBER_JOINED in repository.preferences.enabledKinds)
        }
    }

    @Test
    fun corrupt_personal_library_and_notification_caches_are_removed() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "personalLibrary", "{not-json")
        cache.write("dev:alex", "notifications", "{not-json")
        cache.write("dev:alex", "notificationPreferences", "{not-json")

        val personal = HttpPersonalLibraryRepository(
            "http://127.0.0.1:1",
            DevApiAuth("alex"),
            cache = cache,
        )
        assertTrue(personal.items.isEmpty())
        assertNull(cache.read("dev:alex", "personalLibrary"))

        val notifications = HttpNotificationsRepository(
            "http://127.0.0.1:1",
            DevApiAuth("alex"),
            cache = cache,
        )
        assertTrue(notifications.notifications.isEmpty())
        assertFalse(notifications.preferencesLoaded)
        assertNull(cache.read("dev:alex", "notifications"))
        assertNull(cache.read("dev:alex", "notificationPreferences"))
    }

    @Test
    fun meeting_mutation_while_calendar_range_active_updates_range_and_drops_default_cache() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        val from = Instant.parse("2026-04-01T00:00:00Z")
        val to = Instant.parse("2026-05-01T00:00:00Z")
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(from, to, ApiContractFixtures.MEETINGS_JSON),
        )
        val newMeetings = ApiContractFixtures.MEETINGS_JSON.replace("meeting-1", "meeting-new")
        val created = java.util.concurrent.atomic.AtomicBoolean(false)
        TestHttpServer(concurrentConnections = true) { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path.startsWith("/clubs/club-1/meetings?") ->
                    TestResponse(200, if (created.get()) newMeetings else ApiContractFixtures.MEETINGS_JSON)
                request.method == "POST" && request.path == "/clubs/club-1/meetings" -> {
                    created.set(true)
                    TestResponse(201, newMeetings)
                }
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            repository.loadCalendar(from, to)
            waitUntil("range request completes") {
                server.requests.any { it.path.startsWith("/clubs/club-1/meetings?") } &&
                    repository.errorMessage == null
            }
            assertTrue(
                awaitCallback {
                    repository.createMeeting(Instant.parse("2026-05-02T18:00:00Z"), null, true, it)
                }.isSuccess,
            )
            waitUntil("new meeting applied") { repository.meetings.any { it.id == "meeting-new" } }
            val cachedRange = parseMeetingsRangeCache(cache.read("dev:alex", "meetingsRange:club-1")!!)
            assertTrue(cachedRange.payload.contains("meeting-new"))
            assertNull("default meetings cache should be invalidated", cache.read("dev:alex", "meetings:club-1"))
            server.close()
            repository.loadMeetings()
            waitUntil("offline default meetings error surfaces") { repository.errorMessage != null }
            assertTrue(repository.meetings.any { it.id == "meeting-new" })
        }
    }

    @Test
    fun meeting_mutation_in_default_mode_updates_default_and_drops_range_cache() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        val from = Instant.parse("2026-04-01T00:00:00Z")
        val to = Instant.parse("2026-05-01T00:00:00Z")
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(from, to, ApiContractFixtures.MEETINGS_JSON),
        )
        val newMeetings = ApiContractFixtures.MEETINGS_JSON.replace("meeting-1", "meeting-new")
        val created = java.util.concurrent.atomic.AtomicBoolean(false)
        TestHttpServer(concurrentConnections = true) { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, if (created.get()) newMeetings else ApiContractFixtures.MEETINGS_JSON)
                request.method == "POST" && request.path == "/clubs/club-1/meetings" -> {
                    created.set(true)
                    TestResponse(201, newMeetings)
                }
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            assertTrue(
                awaitCallback {
                    repository.createMeeting(Instant.parse("2026-05-02T18:00:00Z"), null, true, it)
                }.isSuccess,
            )
            waitUntil("new meeting applied") { repository.meetings.any { it.id == "meeting-new" } }
            assertTrue(cache.read("dev:alex", "meetings:club-1").orEmpty().contains("meeting-new"))
            assertNull("range meetings cache should be invalidated", cache.read("dev:alex", "meetingsRange:club-1"))
        }
    }

    @Test
    fun stale_meetings_refresh_does_not_overwrite_newer_mutation_or_cache() {
        val cache = InMemorySnapshotCache()
        val initialMeetingsRequest = CountDownLatch(1)
        val releaseStaleRefresh = CountDownLatch(1)
        val defaultGets = java.util.concurrent.atomic.AtomicInteger(0)
        val newMeetings = ApiContractFixtures.MEETINGS_JSON.replace("meeting-1", "meeting-new")
        TestHttpServer(concurrentConnections = true) { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" -> {
                    if (defaultGets.incrementAndGet() == 1) {
                        initialMeetingsRequest.countDown()
                        releaseStaleRefresh.await(5, TimeUnit.SECONDS)
                        TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                    } else {
                        TestResponse(200, newMeetings)
                    }
                }
                request.method == "POST" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(201, newMeetings)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            assertTrue(initialMeetingsRequest.await(5, TimeUnit.SECONDS))
            assertTrue(
                awaitCallback {
                    repository.createMeeting(Instant.parse("2026-05-02T18:00:00Z"), null, true, it)
                }.isSuccess,
            )
            waitUntil("new meeting applied and cached") {
                repository.meetings.any { it.id == "meeting-new" } &&
                    cache.read("dev:alex", "meetings:club-1").orEmpty().contains("meeting-new")
            }
            releaseStaleRefresh.countDown()
            waitUntil("stale refresh completes") { !repository.isLoading }
            assertTrue(repository.meetings.any { it.id == "meeting-new" })
            assertTrue(cache.read("dev:alex", "meetings:club-1").orEmpty().contains("meeting-new"))
        }
    }

    @Test
    fun sign_out_clear_blocks_in_flight_cache_writes() {
        val cache = InMemorySnapshotCache()
        val requestSeen = CountDownLatch(1)
        val release = CountDownLatch(1)
        TestHttpServer(concurrentConnections = true) { request ->
            when (request.method to request.path) {
                "GET" to "/me/library" -> {
                    requestSeen.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                }
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpPersonalLibraryRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            assertTrue(requestSeen.await(5, TimeUnit.SECONDS))
            cache.clear()
            release.countDown()
            waitUntil("response still applies in memory") { repository.items.isNotEmpty() }
            assertNull(cache.read("dev:alex", "personalLibrary"))
        }
    }

    @Test
    fun forbidden_proposals_clear_in_memory_and_cached_snapshot() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "proposals:club-1", ApiContractFixtures.PROPOSALS_JSON)
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/proposals" ->
                    TestResponse(403, """{"error":"Not a member"}""")
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            repository.loadProposals()
            waitUntil("proposals error surfaces") { repository.errorMessage == "Not a member" }
            assertTrue(repository.proposals.isEmpty())
            assertNull(cache.read("dev:alex", "proposals:club-1"))
        }
    }

    @Test
    fun forbidden_personal_library_clears_in_memory_and_cached_snapshot() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "personalLibrary", ApiContractFixtures.PERSONAL_LIBRARY_JSON)
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/me/library" -> TestResponse(403, """{"error":"Forbidden"}""")
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpPersonalLibraryRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("personal library error surfaces") { repository.errorMessage == "Forbidden" }
            assertTrue(repository.items.isEmpty())
            assertNull(cache.read("dev:alex", "personalLibrary"))
        }
    }

    @Test
    fun club_library_mutation_invalidates_cached_personal_library_but_refresh_does_not() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "personalLibrary", ApiContractFixtures.PERSONAL_LIBRARY_JSON)
        val mutated = ApiContractFixtures.LIBRARY_JSON.replace("Smoke Club", "Mutated Club")
        TestHttpServer { request ->
            when {
                request.method == "GET" && request.path == "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                request.method == "GET" && request.path == "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                request.method == "PUT" && request.path == "/clubs/club-1/books/book-hardcover-101/hidden" ->
                    TestResponse(200, mutated)
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            assertEquals(
                ApiContractFixtures.PERSONAL_LIBRARY_JSON,
                cache.read("dev:alex", "personalLibrary"),
            )
            assertTrue(
                awaitCallback { repository.setHidden("book-hardcover-101", true, it) }.isSuccess,
            )
            assertNull(cache.read("dev:alex", "personalLibrary"))
            assertEquals(mutated, cache.read("dev:alex", "library:club-1"))
        }
    }

    @Test
    fun personal_library_mutation_invalidates_cached_club_snapshots() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "library:club-1", ApiContractFixtures.LIBRARY_JSON)
        cache.write("dev:alex", "meetings:club-1", ApiContractFixtures.MEETINGS_JSON)
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
                ApiContractFixtures.MEETINGS_JSON,
            ),
        )
        cache.write("dev:alex", "proposals:club-1", ApiContractFixtures.PROPOSALS_JSON)
        cache.write("dev:alex", "joinRequests:club-1", """{"requests":[]}""")
        cache.write("dev:alex", "clubs", ApiContractFixtures.CLUBS_JSON)
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/me/library" -> TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                "POST" to "/me/clear" ->
                    TestResponse(200, ApiContractFixtures.EMPTY_PERSONAL_LIBRARY_JSON)
                else -> TestResponse(404, """{"error":"unexpected"}""")
            }
        }.use { server ->
            val repository = HttpPersonalLibraryRepository(
                server.baseUrl,
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("personal library loads") {
                !repository.isLoading && repository.items.isNotEmpty()
            }
            assertTrue(
                awaitCallback { repository.clearAll(DataScope.PERSONAL, it) }.isSuccess,
            )
            assertNull(cache.read("dev:alex", "library:club-1"))
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            assertNull(cache.read("dev:alex", "meetingsRange:club-1"))
            assertNull(cache.read("dev:alex", "proposals:club-1"))
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            assertEquals(
                ApiContractFixtures.EMPTY_PERSONAL_LIBRARY_JSON,
                cache.read("dev:alex", "personalLibrary"),
            )
            assertEquals(ApiContractFixtures.CLUBS_JSON, cache.read("dev:alex", "clubs"))
        }
    }

    @Test
    fun approved_meeting_affecting_proposal_invalidates_other_meeting_cache() {
        val cache = InMemorySnapshotCache()
        cache.write(
            "dev:alex",
            "meetingsRange:club-1",
            encodeMeetingsRangeCache(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
                ApiContractFixtures.MEETINGS_JSON,
            ),
        )
        TestHttpServer { request ->
            when (request.method to request.path) {
                "GET" to "/clubs/club-1/library" ->
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                "GET" to "/clubs/club-1/meetings" ->
                    TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
                "POST" to "/clubs/club-1/proposals" ->
                    TestResponse(201, ApiContractFixtures.PROPOSALS_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            waitUntil("initial refresh completes") {
                server.requests.any { it.path == "/clubs/club-1/meetings" } && !repository.isLoading
            }
            assertTrue(
                awaitCallback {
                    repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-hardcover-101", onResult = it)
                }.isSuccess,
            )
            waitUntil("approved proposal refresh completes") {
                server.requests.count { it.path == "/clubs/club-1/library" } >= 2 && !repository.isLoading
            }
            assertNull(cache.read("dev:alex", "meetingsRange:club-1"))
            assertEquals(ApiContractFixtures.MEETINGS_JSON, cache.read("dev:alex", "meetings:club-1"))
        }
    }

    @Test
    fun corrupt_new_cache_entries_are_removed_and_ignored() {
        val cache = InMemorySnapshotCache()
        cache.write("dev:alex", "meetings:club-1", "{not-json")
        cache.write("dev:alex", "meetingsRange:club-1", "{not-json")
        cache.write("dev:alex", "proposals:club-1", "{not-json")
        cache.write("dev:alex", "joinRequests:club-1", "{not-json")
        TestHttpServer {
            TestResponse(503, """{"error":"offline"}""")
        }.use { server ->
            val repository = HttpClubRepository(
                server.baseUrl,
                "club-1",
                DevApiAuth("alex"),
                cache = cache,
            )
            assertNull(cache.read("dev:alex", "meetings:club-1"))
            repository.loadProposals()
            repository.loadJoinRequests()
            repository.loadCalendar(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
            )
            assertNull(cache.read("dev:alex", "meetingsRange:club-1"))
            assertNull(cache.read("dev:alex", "proposals:club-1"))
            assertNull(cache.read("dev:alex", "joinRequests:club-1"))
            assertTrue(repository.meetings.isEmpty())
            assertTrue(repository.proposals.isEmpty())
            assertTrue(repository.joinRequests.isEmpty())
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
