package com.flo.mediaclub.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.flo.mediaclub.BuildConfig
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.data.Club
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.InMemoryClubsRepository
import com.flo.mediaclub.data.InMemoryPersonalLibraryRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.PersonalItem
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Deterministic visual tour for scripts/device-matrix.
 *
 * Each screen renders with in-memory fixture data (no network, no backend,
 * no Coil cover downloads, no live clock in visible output) in both the light
 * and dark brand themes. The matrix runner invokes only this class with:
 *
 *   -e deviceMatrix true -e class com.flo.mediaclub.ui.DeviceMatrixVisualTest
 *
 * It writes PNGs plus manifest.json into the app's internal files/device-matrix
 * directory. The runner pulls them with `run-as` on the debuggable APK.
 * Normal `connectedDebugAndroidTest` runs skip this class via the assume below.
 */
class DeviceMatrixVisualTest {
    @get:Rule
    val composeRule = createComposeRule()

    private data class MatrixShot(
        val id: String,
        val label: String,
        val expectedText: String,
        val content: @Composable () -> Unit,
    )

    @Test
    fun capture_matrix_screens() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Run through scripts/device-matrix/matrix.mjs",
            args.getString("deviceMatrix") == "true",
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outputDir = File(context.filesDir, "device-matrix").apply {
            deleteRecursively()
            mkdirs()
        }
        val entries = JSONArray()
        val failures = mutableListOf<String>()
        val manifest = JSONObject()
            .put("appVersionName", BuildConfig.VERSION_NAME)
            .put("appVersionCode", BuildConfig.VERSION_CODE)
            .put("package", context.packageName)

        var currentShot by mutableStateOf<MatrixShot?>(null)
        var dark by mutableStateOf(false)
        composeRule.setContent {
            MediaClubTheme(darkTheme = dark) {
                val shot = currentShot
                if (shot != null) {
                    key(shot.id, dark) { shot.content() }
                }
            }
        }

        for (shot in matrixShots { dark }) {
            for (theme in listOf("light", "dark")) {
                val isDark = theme == "dark"
                val file = "${shot.id}__${theme}.png"
                val checkErrors = mutableListOf<String>()
                try {
                    dark = isDark
                    currentShot = shot
                    composeRule.waitForIdle()
                    try {
                        composeRule.onAllNodesWithText(shot.expectedText, substring = true)
                            .onFirst()
                            .assertIsDisplayed()
                    } catch (error: Throwable) {
                        checkErrors += error.message ?: error::class.java.simpleName
                    }
                    val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
                    val entry = JSONObject()
                        .put("id", shot.id)
                        .put("label", shot.label)
                        .put("theme", theme)
                        .put("expectedText", shot.expectedText)
                        .put("file", file)
                        .put("width", bitmap.width)
                        .put("height", bitmap.height)
                    if (checkErrors.isNotEmpty()) {
                        entry.put("checkErrors", JSONArray(checkErrors))
                        failures += "${shot.id}__${theme}: ${checkErrors.joinToString("; ")}"
                    }
                    FileOutputStream(File(outputDir, file)).use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            throw IllegalStateException("PNG compression failed")
                        }
                    }
                    entries.put(entry)
                } catch (error: Throwable) {
                    failures += "${shot.id}__${theme}: capture failed: ${error.message ?: error::class.java.simpleName}"
                }
            }
        }

        manifest.put("entries", entries)
        File(outputDir, "manifest.json").writeText(manifest.toString(2))
        if (failures.isNotEmpty()) {
            // Manifest and captures are written first; the matrix runner still pulls them
            // and flags the failed screens for manual review.
            fail("Visual matrix capture failures:\n" + failures.joinToString("\n"))
        }
    }

    private fun matrixShots(darkTheme: () -> Boolean): List<MatrixShot> {
        val fixedCompleted = Instant.parse("2026-12-24T18:00:00Z")
        val now = Instant.now()
        val recent = now.minusSeconds(60)
        val older = now.minusSeconds(600)

        val dune = ClubBook(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            title = "Dune",
            authors = listOf("Frank Herbert"),
            totalPages = 412,
            totalChapters = 22,
            activity = ItemActivity(lastActivityAt = recent),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 180, 412),
                    rating = null,
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 412, 412),
                    completed = true,
                    completedAt = fixedCompleted,
                    rating = Rating.of(8.5),
                    liked = true,
                ),
            ),
            mediaType = MediaType.BOOK,
            genres = listOf("Science Fiction", "Classics"),
            releaseYear = 1965,
            overview = "A young duke navigates politics, prophecy, and survival on a desert planet.",
            providerRating = 8.4,
            providerRatingCount = 12_345,
        )
        val longTitleBook = ClubBook(
            id = "book-hardcover-2",
            mediaId = "hardcover:2",
            title = "The Extraordinarily Long and Unwieldy Title of a Book Club Selection",
            authors = listOf("A. Very Long Author Name", "Another Collaborating Author"),
            totalPages = 520,
            totalChapters = 34,
            activity = ItemActivity(lastActivityAt = older),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 52, 520),
                    rating = Rating.of(6.0),
                    liked = false,
                ),
            ),
            mediaType = MediaType.BOOK,
            genres = listOf("Literary Fiction", "Historical"),
            releaseYear = 2024,
            overview = "A deliberately long test fixture used to exercise wrapping and truncation.",
            providerRating = 7.1,
            providerRatingCount = 840,
        )
        val arrival = ClubBook(
            id = "movie-tmdb-329865",
            mediaId = "tmdb_movie:329865",
            title = "Arrival",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            activity = ItemActivity(lastActivityAt = recent),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = fixedCompleted,
                    rating = Rating.of(9.0),
                    liked = true,
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = fixedCompleted,
                    rating = Rating.of(8.0),
                ),
            ),
            mediaType = MediaType.MOVIE,
            genres = listOf("Science Fiction", "Drama"),
            releaseYear = 2016,
            overview = "A linguist is recruited to communicate with visitors from another world.",
            providerRating = 7.9,
            providerRatingCount = 5_432,
        )
        val andor = ClubBook(
            id = "tv-tmdb-83867",
            mediaId = "tmdb_tv:83867",
            title = "Andor",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            activity = ItemActivity(lastActivityAt = recent),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.SeasonEpisode(1, 2, listOf(12, 12, 12, 12, 12)),
                    liked = true,
                ),
                "maya" to Participation(
                    progress = Progress.SeasonEpisode(2, 4, listOf(12, 12, 12, 12, 12)),
                ),
            ),
            mediaType = MediaType.TV,
            genres = listOf("Science Fiction", "Drama"),
            releaseYear = 2022,
            totalSeasons = 5,
            totalEpisodes = 60,
            seasonEpisodeCounts = listOf(12, 12, 12, 12, 12),
            overview = "A thief becomes a reluctant rebel in the early days of the Rebellion.",
        )

        fun clubRepository(): InMemoryClubRepository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
            initialBooks = listOf(dune, longTitleBook, arrival, andor),
            currentMemberId = "alex",
            initialClub = Club("book-club", "Book Club"),
        )

        val personalRepository = InMemoryPersonalLibraryRepository(
            initialItems = listOf(
                PersonalItem(
                    mediaId = "hardcover:1",
                    title = "Dune",
                    authors = listOf("Frank Herbert"),
                    totalPages = 412,
                    totalChapters = 22,
                    mediaType = MediaType.BOOK,
                    genres = listOf("Science Fiction", "Classics"),
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 180, 412),
                        rating = Rating.of(8.5),
                        liked = true,
                    ),
                ),
                PersonalItem(
                    mediaId = "tmdb_movie:329865",
                    title = "Arrival",
                    authors = emptyList(),
                    mediaType = MediaType.MOVIE,
                    genres = listOf("Science Fiction", "Drama"),
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                        completed = true,
                        completedAt = fixedCompleted,
                        rating = Rating.of(9.0),
                        liked = true,
                        answers = mapOf("default-one-word-review" to "Luminous"),
                    ),
                ),
            ),
        )

        val clubsRepository = InMemoryClubsRepository(
            initialClubs = listOf(
                Club("book-club", "Book Club"),
                Club("scifi", "Science Fiction & Fantasy Readers", privacy = "PUBLIC"),
                Club("graphic", "Graphic Novels"),
            ),
        )

        return listOf(
            MatrixShot(
                id = "signin",
                label = "Sign in",
                expectedText = "Sign in to see your club library",
                content = {
                    SignInScreen(state = AuthUiState.SignedOut, onSignIn = {})
                },
            ),
            MatrixShot(
                id = "clubs",
                label = "My Clubs",
                expectedText = "My Clubs",
                content = {
                    ClubsScreen(
                        repository = clubsRepository,
                        onOpenClub = {},
                        onPersonalLibrary = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "library_ongoing",
                label = "Club library — Ongoing",
                expectedText = "Dune",
                content = {
                    LibraryScreen(
                        repository = clubRepository(),
                        onBookClick = {},
                        libraryView = LibraryView.ONGOING,
                        onBackToClubs = {},
                        onMeetings = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "library_archive",
                label = "Club library — Archive",
                expectedText = "Avg completion:",
                content = {
                    LibraryScreen(
                        repository = clubRepository(),
                        onBookClick = {},
                        libraryView = LibraryView.CLUB_LIBRARY,
                        onBackToClubs = {},
                        onMeetings = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "library_charts",
                label = "Club library — Charts",
                expectedText = "Club rating",
                content = {
                    LibraryScreen(
                        repository = clubRepository(),
                        onBookClick = {},
                        libraryView = LibraryView.CHARTS,
                        onBackToClubs = {},
                        onMeetings = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "item_detail",
                label = "Item detail",
                expectedText = "Dune",
                content = {
                    ItemDetailScreen(
                        repository = clubRepository(),
                        bookId = "book-hardcover-1",
                        onBack = {},
                    )
                },
            ),
            MatrixShot(
                id = "personal_library",
                label = "My Library",
                expectedText = "My Library",
                content = {
                    PersonalLibraryScreen(
                        repository = personalRepository,
                        onBack = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "home_settings",
                label = "Home settings",
                expectedText = "Settings",
                content = {
                    HomeSettingsScreen(
                        onBack = {},
                        onSignOut = {},
                        onOpenNotificationPreferences = {},
                        darkMode = darkTheme(),
                        onDarkModeChange = {},
                    )
                },
            ),
        )
    }
}
