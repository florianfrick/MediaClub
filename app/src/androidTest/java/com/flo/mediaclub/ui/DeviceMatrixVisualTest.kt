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
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import coil.Coil
import coil.request.ImageRequest
import com.flo.mediaclub.BuildConfig
import com.flo.mediaclub.R
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.data.Club
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.InMemoryClubsRepository
import com.flo.mediaclub.data.InMemoryPersonalLibraryRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.data.PersonalItem
import com.flo.mediaclub.data.PublicClub
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import kotlinx.coroutines.runBlocking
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
        val dynamic: Boolean = false,
        val captureScreen: Boolean = false,
        val prepare: (() -> Unit)? = null,
        val content: @Composable () -> Unit,
    )

    private class MatrixNotificationsRepository(
        initial: List<ClubNotification> = emptyList(),
    ) : NotificationsRepository {
        override var notifications by mutableStateOf(initial)
        override var isLoading by mutableStateOf(false)
        override var errorMessage by mutableStateOf<String?>(null)
        override var preferences by mutableStateOf(NotificationPreferences())

        override fun refresh() = Unit
        override fun refreshPreferences() = Unit
        override fun setNotificationKindEnabled(kind: NotificationKind, enabled: Boolean) = Unit
        override fun registerDeviceToken(fid: String) = Unit
        override fun unregisterDeviceToken(fid: String, onDone: () -> Unit) = onDone()
        override fun markRead(notificationId: String) {
            notifications = notifications.map { if (it.id == notificationId) it.copy(read = true) else it }
        }

        override fun markAllRead() {
            notifications = notifications.map { it.copy(read = true) }
        }

        override fun markItemRead(clubId: String, bookId: String) = Unit
    }

    @Test
    fun capture_matrix_screens() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Run through scripts/device-matrix/matrix.mjs",
            args.getString("deviceMatrix") == "true",
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val imageLoader = Coil.imageLoader(context)
        runBlocking {
            listOf(
                R.drawable.cover_dune,
                R.drawable.cover_long_title,
                R.drawable.cover_arrival,
                R.drawable.cover_andor,
            ).forEach { resId ->
                imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data("android.resource://${context.packageName}/$resId")
                        .build(),
                )
            }
        }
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
                    if (shot.prepare != null) {
                        shot.prepare.invoke()
                        composeRule.waitForIdle()
                    }
                    Thread.sleep(80)
                    try {
                        composeRule.onAllNodesWithText(shot.expectedText, substring = true)
                            .onFirst()
                            .assertIsDisplayed()
                    } catch (error: Throwable) {
                        checkErrors += error.message ?: error::class.java.simpleName
                    }
                    checkErrors += composeRule.accessibilityErrors()
                    val bitmap = if (shot.captureScreen) {
                        val instrumentation = InstrumentationRegistry.getInstrumentation()
                        instrumentation.waitForIdleSync()
                        instrumentation.uiAutomation.takeScreenshot()
                            ?: throw IllegalStateException("Device screenshot failed")
                    } else {
                        val roots = composeRule.onAllNodes(isRoot())
                        val rootCount = roots.fetchSemanticsNodes().size
                        val captureTarget = if (rootCount > 1) roots[rootCount - 1] else composeRule.onRoot()
                        captureTarget.captureToImage().asAndroidBitmap()
                    }
                    val entry = JSONObject()
                        .put("id", shot.id)
                        .put("label", shot.label)
                        .put("theme", theme)
                        .put("expectedText", shot.expectedText)
                        .put("dynamic", shot.dynamic)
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
        fun cover(resId: Int) = "android.resource://com.flo.mediaclub/$resId"

        val dune = ClubBook(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            title = "Dune",
            authors = listOf("Frank Herbert"),
            totalPages = 412,
            totalChapters = 22,
            coverUrl = cover(R.drawable.cover_dune),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 180, 412),
                    rating = null,
                    lastReadingActivityAt = recent,
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 412, 412),
                    completed = true,
                    completedAt = fixedCompleted,
                    lastReadingActivityAt = recent,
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
            coverUrl = cover(R.drawable.cover_long_title),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 52, 520),
                    rating = Rating.of(6.0),
                    liked = false,
                    lastReadingActivityAt = older,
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
            coverUrl = cover(R.drawable.cover_arrival),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = fixedCompleted,
                    lastReadingActivityAt = recent,
                    rating = Rating.of(9.0),
                    liked = true,
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = fixedCompleted,
                    lastReadingActivityAt = recent,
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
            coverUrl = cover(R.drawable.cover_andor),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.SeasonEpisode(1, 2, listOf(12, 12, 12, 12, 12)),
                    liked = true,
                    lastReadingActivityAt = recent,
                ),
                "maya" to Participation(
                    progress = Progress.SeasonEpisode(2, 4, listOf(12, 12, 12, 12, 12)),
                    lastReadingActivityAt = older,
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
                    coverUrl = cover(R.drawable.cover_dune),
                    mediaType = MediaType.BOOK,
                    genres = listOf("Science Fiction", "Classics"),
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 180, 412),
                        rating = Rating.of(8.5),
                        liked = true,
                        lastReadingActivityAt = recent,
                    ),
                ),
                PersonalItem(
                    mediaId = "tmdb_movie:329865",
                    title = "Arrival",
                    authors = emptyList(),
                    coverUrl = cover(R.drawable.cover_arrival),
                    mediaType = MediaType.MOVIE,
                    genres = listOf("Science Fiction", "Drama"),
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                        completed = true,
                        completedAt = fixedCompleted,
                        lastReadingActivityAt = recent,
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
        val emptyClubsRepository = InMemoryClubsRepository(initialClubs = emptyList())
        val emptyPersonalRepository = InMemoryPersonalLibraryRepository(initialItems = emptyList())
        val notificationsRepository = MatrixNotificationsRepository(
            listOf(
                ClubNotification(
                    id = "notification-1",
                    clubId = "book-club",
                    clubName = "Book Club",
                    kind = NotificationKind.COMPLETED,
                    actorId = "maya",
                    actorName = "Maya",
                    bookId = dune.id,
                    bookTitle = dune.title,
                    createdAt = fixedCompleted,
                    read = false,
                ),
                ClubNotification(
                    id = "notification-2",
                    clubId = "book-club",
                    clubName = "Book Club",
                    kind = NotificationKind.RATED,
                    actorId = "maya",
                    actorName = "Maya",
                    bookId = arrival.id,
                    bookTitle = arrival.title,
                    createdAt = fixedCompleted.minusSeconds(3_600),
                    read = true,
                ),
            ),
        )
        val preferencesRepository = MatrixNotificationsRepository()
        val publicPreview = PublicClub(
            club = Club("scifi", "Science Fiction & Fantasy Readers", privacy = "PUBLIC"),
            members = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
            books = listOf(dune, arrival, andor),
            questions = listOf(Questions.defaultQuestion),
            meetings = emptyList(),
            series = emptyList(),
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
                id = "signin_error",
                label = "Sign in — error",
                expectedText = "Try again",
                content = {
                    SignInScreen(
                        state = AuthUiState.Error("Could not reach sign-in. Check your connection and try again."),
                        onSignIn = {},
                    )
                },
            ),
            MatrixShot(
                id = "username",
                label = "Choose username",
                expectedText = "Choose a username",
                content = {
                    UsernameScreen(onSubmit = { Result.success(Unit) }, onSignOut = {})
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
                id = "clubs_empty",
                label = "My Clubs — empty",
                expectedText = "No clubs yet",
                content = {
                    ClubsScreen(
                        repository = emptyClubsRepository,
                        onOpenClub = {},
                        onPersonalLibrary = {},
                        onSettings = {},
                    )
                },
            ),
            MatrixShot(
                id = "notifications",
                label = "Notifications",
                expectedText = "Maya completed",
                content = {
                    NotificationsScreen(
                        repository = notificationsRepository,
                        onBack = {},
                        onOpenPreferences = {},
                    )
                },
            ),
            MatrixShot(
                id = "notification_preferences",
                label = "Notification preferences",
                expectedText = "Media activity",
                content = {
                    NotificationPreferencesScreen(
                        repository = preferencesRepository,
                        onBack = {},
                    )
                },
            ),
            MatrixShot(
                id = "public_club",
                label = "Public club preview",
                expectedText = "Read-only preview",
                content = {
                    PublicClubScreen(
                        preview = publicPreview,
                        onSignIn = {},
                    )
                },
            ),
            MatrixShot(
                id = "library_ongoing",
                label = "Club library — Club Activity",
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
                id = "item_detail_progress",
                label = "Item detail — progress dialog",
                expectedText = "Total 412 pages",
                dynamic = true,
                captureScreen = true,
                prepare = {
                    composeRule.onNodeWithText("Update progress").performClick()
                },
                content = {
                    ItemDetailScreen(
                        repository = clubRepository(),
                        bookId = "book-hardcover-1",
                        onBack = {},
                    )
                },
            ),
            MatrixShot(
                id = "item_detail_questions",
                label = "Item detail — Questions dialog",
                expectedText = "Questions are optional",
                dynamic = true,
                captureScreen = true,
                prepare = {
                    composeRule.onNodeWithText("Questions").performClick()
                },
                content = {
                    ItemDetailScreen(
                        repository = clubRepository(),
                        bookId = "book-hardcover-1",
                        onBack = {},
                    )
                },
            ),
            MatrixShot(
                id = "item_detail_rating",
                label = "Item detail — rating dialog",
                expectedText = "Complete & rate",
                dynamic = true,
                captureScreen = true,
                prepare = {
                    composeRule.onNodeWithText("★ —").performClick()
                },
                content = {
                    ItemDetailScreen(
                        repository = clubRepository(),
                        bookId = "book-hardcover-1",
                        onBack = {},
                    )
                },
            ),
            MatrixShot(
                id = "add_media",
                label = "Add media dialog",
                expectedText = "Add media",
                dynamic = true,
                captureScreen = true,
                content = {
                    AddMediaDialog(
                        onDismiss = {},
                        onSearchBooks = { _, callback -> callback(Result.success(emptyList())) },
                        onAddBook = { _, _, callback -> callback(Result.success(Unit)) },
                        onSearchMedia = { _, _, callback -> callback(Result.success(emptyList())) },
                        onAddMedia = { _, _, callback -> callback(Result.success(Unit)) },
                    )
                },
            ),
            MatrixShot(
                id = "club_settings",
                label = "Club settings",
                expectedText = "Club settings",
                content = {
                    ClubSettingsScreen(
                        repository = clubRepository(),
                        onBack = {},
                        onLeft = {},
                        onClubDeleted = {},
                        onSignOut = {},
                    )
                },
            ),
            MatrixShot(
                id = "meetings",
                label = "Meetings calendar",
                expectedText = "Timed meetings are shown",
                dynamic = true,
                content = {
                    MeetingsScreen(
                        repository = clubRepository(),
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
                id = "personal_library_empty",
                label = "My Library — empty",
                expectedText = "Nothing tracked yet",
                content = {
                    PersonalLibraryScreen(
                        repository = emptyPersonalRepository,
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
