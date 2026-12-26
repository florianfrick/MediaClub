package com.flo.mediaclub.data

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class ClubJsonParsingTest {
    @Test
    fun library_snapshot_parses_books_participation_media_types_and_questions() {
        val snapshot = parseLibrarySnapshot(ApiContractFixtures.LIBRARY_JSON)

        assertEquals("club-1", snapshot.club.id)
        assertEquals("Smoke Club", snapshot.club.name)
        assertEquals("PUBLIC", snapshot.club.privacy)
        assertEquals(listOf("alex", "maya"), snapshot.members.map { it.id })
        assertTrue(snapshot.members.all { it.status == "ACTIVE" && !it.isFormer })
        assertEquals("alex", snapshot.currentMemberId)
        assertEquals(listOf("book-hardcover-101", "movie-tmdb-550"), snapshot.books.map { it.id })

        val dune = snapshot.books[0]
        assertEquals("hardcover:101", dune.mediaId)
        assertEquals("Dune", dune.title)
        assertEquals(listOf("Frank Herbert"), dune.authors)
        assertEquals(320, dune.totalPages)
        assertEquals(12, dune.totalChapters)
        assertEquals(listOf(1, 27, 54), dune.chapterStartPages)
        assertEquals(3600, dune.audioSeconds)
        assertEquals("https://example.com/dune.jpg", dune.coverUrl)
        assertEquals(1965, dune.releaseYear)
        assertEquals(MediaType.BOOK, dune.mediaType)
        assertEquals(8.4, dune.providerRating!!, 0.0)
        assertEquals(4821, dune.providerRatingCount)
        assertNull(dune.overview)
        assertEquals(Instant.parse("2026-02-01T00:00:00Z"), dune.createdAt)

        val alex = dune.participation.getValue("alex")
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 10, 320), alex.progress)
        assertFalse(alex.completed)
        assertNull(alex.completedAt)
        assertEquals(Instant.parse("2026-03-01T18:00:00Z"), alex.lastReadingActivityAt)
        assertNull(alex.rating)
        assertFalse(alex.liked)
        assertTrue(alex.answers.isEmpty())
        assertFalse(alex.hidden)
        assertFalse(alex.skipped)

        val maya = dune.participation.getValue("maya")
        assertEquals(Progress.Untracked, maya.progress)
        assertTrue(maya.completed)
        assertEquals(Instant.parse("2026-02-20T12:00:00Z"), maya.completedAt)
        assertEquals(Rating.of(8.5), maya.rating)
        assertTrue(maya.liked)
        assertEquals(
            mapOf("q-club" to "Loved it", "default-one-word-review" to "Triumph"),
            maya.answers,
        )
        assertFalse(maya.hidden)
        assertFalse(maya.skipped)

        val movie = snapshot.books[1]
        assertEquals("tmdb_movie:550", movie.mediaId)
        assertEquals(MediaType.MOVIE, movie.mediaType)
        assertEquals("A movie overview.", movie.overview)
        assertEquals(8.8, movie.providerRating!!, 0.0)
        assertEquals(31000, movie.providerRatingCount)
        assertTrue(movie.authors.isEmpty())
        assertNull(movie.totalPages)
        assertNull(movie.totalChapters)
        assertNull(movie.audioSeconds)

        assertEquals(3, snapshot.questions.size)
        val defaultQuestion = snapshot.questions.first()
        assertTrue(defaultQuestion.default)
        assertEquals("default-one-word-review", defaultQuestion.id)
        assertEquals(QuestionScope.CLUB, defaultQuestion.scope)
        val clubQuestion = snapshot.questions[1]
        assertEquals("q-club", clubQuestion.id)
        assertEquals("What did you think?", clubQuestion.prompt)
        assertFalse(clubQuestion.default)
        val mediaQuestion = snapshot.questions[2]
        assertEquals("q-media", mediaQuestion.id)
        assertEquals(QuestionScope.MEDIA_TYPE, mediaQuestion.scope)
        assertEquals(MediaType.MOVIE, mediaQuestion.mediaType)
    }

    @Test
    fun library_snapshot_parses_combined_tv_progress_and_metadata() {
        val snapshot = parseLibrarySnapshot(
            """{
              "club":{"id":"club-1","name":"Club","privacy":"PRIVATE"},
              "members":[{"id":"alex","name":"Alex"}],
              "currentMemberId":"alex",
              "books":[
                {
                  "id":"tv-tmdb-1396",
                  "mediaId":"tmdb_tv:1396",
                  "title":"Breaking Bad",
                  "authors":[],
                  "coverUrl":null,
                  "releaseYear":2008,
                  "mediaType":"TV",
                  "overview":"Chemistry teacher.",
                  "genres":["Drama","Crime"],
                  "totalSeasons":5,
                  "totalEpisodes":62,
                  "seasonEpisodeCounts":[7,13,13,13,16],
                  "createdAt":"2026-02-01T00:00:00Z",
                  "participation":{
                    "alex":{
                      "progress":{
                        "method":"SEASON_EPISODE",
                        "current":null,
                        "total":null,
                        "currentSeason":2,
                        "currentEpisode":5,
                        "totalSeasons":5,
                        "totalEpisodes":62,
                        "seasonEpisodeCounts":[7,13,13,13,16]
                      },
                      "completed":false,
                      "rating":null,
                      "liked":false,
                      "answers":{},
                      "completedAt":null,
                      "hidden":false,
                      "skipped":false
                    }
                  }
                }
              ],
              "questions":[]
            }""",
        )
        val show = snapshot.books.single()
        assertEquals(listOf("Drama", "Crime"), show.genres)
        assertEquals(5, show.totalSeasons)
        assertEquals(62, show.totalEpisodes)
        assertEquals(listOf(7, 13, 13, 13, 16), show.seasonEpisodeCounts)
        assertEquals(Instant.parse("2026-02-01T00:00:00Z"), show.createdAt)
        val progress = show.participation.getValue("alex").progress
        assertEquals(
            Progress.SeasonEpisode(2, 5, listOf(7, 13, 13, 13, 16)),
            progress,
        )
        assertEquals(19, show.participation.getValue("alex").displayPercent)
    }

    @Test
    fun library_snapshot_does_not_inject_the_default_question_when_questions_are_absent() {
        val snapshot = parseLibrarySnapshot(
            """{
              "club":{"id":"club-1","name":"Club","privacy":"PRIVATE"},
              "members":[{"id":"alex","name":"Alex"}],
              "currentMemberId":"alex",
              "books":[]
            }""",
        )

        assertTrue(snapshot.questions.isEmpty())
    }

    @Test
    fun meetings_snapshot_parses_rsvps_occurrences_and_series() {
        val snapshot = parseMeetingsSnapshot(ApiContractFixtures.MEETINGS_JSON)

        assertEquals(listOf("alex", "maya"), snapshot.members.map { it.id })
        assertTrue(snapshot.members.all { it.status == "ACTIVE" && !it.isFormer })
        assertEquals("alex", snapshot.currentMemberId)
        assertEquals(2, snapshot.meetings.size)

        val stored = snapshot.meetings[0]
        assertEquals("meeting-1", stored.id)
        assertEquals(MeetingStatus.ACTIVE, stored.status)
        assertEquals(mapOf("alex" to Rsvp.YES, "maya" to Rsvp.NO), stored.rsvps)
        assertNull(stored.bookId)
        assertFalse(stored.virtual)
        assertTrue(stored.hasTime)
        assertNull(stored.seriesId)
        assertNull(stored.pickerId)

        val virtual = snapshot.meetings[1]
        assertEquals("meeting-series-1-20260408", virtual.id)
        assertEquals("book-hardcover-101", virtual.bookId)
        assertTrue(virtual.virtual)
        assertFalse(virtual.hasTime)
        assertEquals("series-1", virtual.seriesId)
        assertEquals("maya", virtual.pickerId)
        assertTrue(virtual.rsvps.isEmpty())

        val series = snapshot.series.single()
        assertEquals("series-1", series.id)
        assertEquals(DayOfWeek.WEDNESDAY, series.dayOfWeek)
        assertEquals(LocalTime.of(19, 30), series.localTime)
        assertEquals("America/Denver", series.timeZone)
        assertEquals(listOf("alex", "maya"), series.rotation)
        assertFalse(series.hasTime)
        assertEquals(LocalDate.of(2026, 4, 1), series.startDate)
        assertEquals(SeriesFrequency.MONTHLY, series.frequency)
    }

    @Test
    fun proposals_snapshot_parses_kinds_outcomes_and_deciders() {
        val snapshot = parseProposalsSnapshot(ApiContractFixtures.PROPOSALS_JSON)

        assertEquals("alex", snapshot.currentMemberId)
        assertEquals(3, snapshot.proposals.size)
        val pending = snapshot.proposals[0]
        assertEquals("proposal-1", pending.id)
        assertEquals(ProposalKind.DELETE_QUESTION, pending.kind)
        assertEquals("q-club", pending.questionId)
        assertEquals(Outcome.PENDING, pending.outcome)
        assertNull(pending.decidedBy)
        assertEquals("alex", pending.createdBy)

        val approved = snapshot.proposals[1]
        assertEquals(ProposalKind.DELETE_ITEM, approved.kind)
        assertEquals("book-hardcover-101", approved.bookId)
        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals("alex", approved.decidedBy)

        val seriesProposal = snapshot.proposals[2]
        assertEquals(ProposalKind.DELETE_SERIES, seriesProposal.kind)
        assertEquals("series-1", seriesProposal.targetId)
        assertEquals(Outcome.PENDING, seriesProposal.outcome)
        assertNull(seriesProposal.decidedBy)
    }

    @Test
    fun public_club_response_combines_library_meetings_and_series_sections() {
        val publicClub = parsePublicClub(ApiContractFixtures.PUBLIC_CLUB_JSON)

        assertEquals("club-1", publicClub.club.id)
        assertEquals("PUBLIC", publicClub.club.privacy)
        assertEquals(listOf("alex"), publicClub.members.map { it.id })
        assertEquals(listOf("book-hardcover-101"), publicClub.books.map { it.id })
        assertEquals(1, publicClub.questions.size)
        assertEquals("meeting-1", publicClub.meetings.single().id)
        assertEquals("series-1", publicClub.series.single().id)
    }

    @Test
    fun club_parser_reads_owner_and_permissions_and_defaults_missing_fields() {
        val club = parseClubJson(
            org.json.JSONObject(
                """{"id":"club-1","name":"Club","privacy":"PRIVATE","ownerId":"alex","permissions":{"deleteItem":"DIRECT","deleteQuestion":"OFF","deleteSeries":"DIRECT","kickMember":"PROPOSE","revokeMemberData":"PROPOSE","deleteClub":"OFF","linkPermission":"NONE"}}""",
            ),
        )
        assertEquals("alex", club.ownerId)
        assertEquals(com.flo.mediaclub.domain.ActionPermission.DIRECT, club.permissions.deleteItem)
        assertEquals(com.flo.mediaclub.domain.ActionPermission.OFF, club.permissions.deleteQuestion)
        assertEquals(com.flo.mediaclub.domain.ActionPermission.DIRECT, club.permissions.deleteSeries)
        assertEquals(com.flo.mediaclub.domain.LinkPermission.NONE, club.permissions.linkPermission)

        val legacy = parseClubJson(org.json.JSONObject("""{"id":"club-2","name":"Old","privacy":"PRIVATE"}"""))
        assertEquals("", legacy.ownerId)
        assertEquals(com.flo.mediaclub.domain.ClubPermissions(), legacy.permissions)
        assertEquals(
            com.flo.mediaclub.domain.ActionPermission.PROPOSE,
            legacy.permissions.deleteSeries,
        )
    }

    @Test
    fun join_requests_snapshot_parses_pending_requests() {
        val requests = parseJoinRequestsSnapshot(
            """{"requests":[{"userId":"zoe","name":"Zoe","requestedAt":"2026-03-01T18:00:00Z"}]}""",
        )
        assertEquals(1, requests.size)
        assertEquals("zoe", requests.single().userId)
        assertEquals("Zoe", requests.single().name)
        assertEquals(Instant.parse("2026-03-01T18:00:00Z"), requests.single().requestedAt)
    }

    @Test
    fun library_snapshot_reads_member_status_and_defaults_missing_to_active() {
        val snapshot = parseLibrarySnapshot(
            """{
              "club":{"id":"club-1","name":"Club","privacy":"PRIVATE"},
              "members":[
                {"id":"alex","name":"Alex"},
                {"id":"maya","name":"Maya","status":"LEFT"},
                {"id":"sam","name":"Sam","status":"KICKED"}
              ],
              "currentMemberId":"alex",
              "books":[]
            }""",
        )

        assertFalse(snapshot.members.first { it.id == "alex" }.isFormer)
        assertTrue(snapshot.members.first { it.id == "maya" }.isFormer)
        assertTrue(snapshot.members.first { it.id == "sam" }.isFormer)
    }

    @Test
    fun participation_parser_trims_answers_and_treats_missing_optional_fields_as_defaults() {
        val participation = org.json.JSONObject(
            """{
              "progress":null,
              "completed":true,
              "rating":null,
              "answers":{"q1":"  good  ","q2":"   "},
              "completedAt":"2026-03-01T18:00:00Z"
            }""",
        ).toParticipation()

        assertEquals(Progress.Untracked, participation.progress)
        assertTrue(participation.completed)
        assertEquals(Instant.parse("2026-03-01T18:00:00Z"), participation.completedAt)
        assertNull(participation.rating)
        assertFalse(participation.liked)
        assertEquals(mapOf("q1" to "good"), participation.answers)
        assertFalse(participation.hidden)
        assertFalse(participation.skipped)
    }
}
