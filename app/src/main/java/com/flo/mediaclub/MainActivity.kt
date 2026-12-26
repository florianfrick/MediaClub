package com.flo.mediaclub

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.flo.mediaclub.auth.AuthConfig
import com.flo.mediaclub.auth.AuthManager
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.data.Club
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubsRepository
import com.flo.mediaclub.data.DevApiAuth
import com.flo.mediaclub.data.HttpClubRepository
import com.flo.mediaclub.data.HttpClubsRepository
import com.flo.mediaclub.data.HttpNotificationsRepository
import com.flo.mediaclub.data.HttpPersonalLibraryRepository
import com.flo.mediaclub.data.HttpPublicClubRepository
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.InMemoryClubsRepository
import com.flo.mediaclub.data.InMemoryPersonalLibraryRepository
import com.flo.mediaclub.data.JoinStatus
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.data.PublicClub
import com.flo.mediaclub.data.SharedPrefsSnapshotCache
import com.flo.mediaclub.data.SnapshotCache
import com.flo.mediaclub.ui.ClubSettingsScreen
import com.flo.mediaclub.ui.ClubsScreen
import com.flo.mediaclub.ui.HomeSettingsScreen
import com.flo.mediaclub.ui.ItemDetailScreen
import com.flo.mediaclub.ui.LibraryScreen
import com.flo.mediaclub.ui.LibraryView
import com.flo.mediaclub.ui.MeetingsScreen
import com.flo.mediaclub.ui.NotificationPreferencesScreen
import com.flo.mediaclub.ui.NotificationsScreen
import com.flo.mediaclub.ui.PersonalItemDetailScreen
import com.flo.mediaclub.ui.PersonalLibraryScreen
import com.flo.mediaclub.ui.PublicClubScreen
import com.flo.mediaclub.ui.SignInScreen
import com.flo.mediaclub.ui.UsernameScreen
import com.flo.mediaclub.ui.theme.MediaClubTheme

class MainActivity : ComponentActivity() {
    private var authManager: AuthManager? = null
    private var pendingInviteCode by mutableStateOf<String?>(null)
    private var pendingNotificationTarget by mutableStateOf<NotificationTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        createNotificationsChannel()
        pendingInviteCode = if (savedInstanceState != null) {
            savedInstanceState.getString(KEY_PENDING_INVITE)
        } else {
            inviteCodeFromIntent(intent)
        }
        pendingNotificationTarget = NotificationTarget.fromIntent(intent)
        // Debug builds default to the local dev stub; release is always Cognito.
        // Gate on DEBUG as well so a release build can never use the dev header.
        val useDevAuth = BuildConfig.DEBUG && BuildConfig.AUTH_MODE == "dev"
        if (!useDevAuth) {
            authManager = AuthManager(applicationContext, AuthConfig.fromBuildConfig())
        }
        setContent {
            val systemDarkTheme = isSystemInDarkTheme()
            var darkModeOverride by remember {
                mutableStateOf(ThemePreference.read(applicationContext))
            }
            val darkTheme = darkModeOverride ?: systemDarkTheme
            val onDarkModeChange: (Boolean) -> Unit = { enabled ->
                ThemePreference.write(applicationContext, enabled)
                darkModeOverride = enabled
            }
            MediaClubTheme(darkTheme = darkTheme) {
                val snapshotCache = remember { SharedPrefsSnapshotCache(applicationContext) }
                LocalNetworkGate {
                    if (useDevAuth) {
                        val auth = remember { DevApiAuth(BuildConfig.DEV_USER_ID) }
                        val clubsRepository = remember {
                            HttpClubsRepository(
                                baseUrl = BuildConfig.API_BASE_URL,
                                auth = auth,
                                cache = snapshotCache,
                            )
                        }
                        val personalLibraryRepository = remember {
                            HttpPersonalLibraryRepository(
                                baseUrl = BuildConfig.API_BASE_URL,
                                auth = auth,
                                cache = snapshotCache,
                            )
                        }
                        val notificationsRepository = remember {
                            HttpNotificationsRepository(
                                baseUrl = BuildConfig.API_BASE_URL,
                                auth = auth,
                                cache = snapshotCache,
                            )
                        }
                        MediaClub(
                            clubsRepository = clubsRepository,
                            personalLibraryRepository = personalLibraryRepository,
                            notificationsRepository = notificationsRepository,
                            clubRepositoryFactory = { clubId ->
                                HttpClubRepository(
                                    baseUrl = BuildConfig.API_BASE_URL,
                                    clubId = clubId,
                                    auth = auth,
                                    cache = snapshotCache,
                                )
                            },
                            pendingInviteCode = pendingInviteCode,
                            onInviteCodeConsumed = { clearPendingInvite() },
                            pendingNotificationTarget = pendingNotificationTarget,
                            onNotificationConsumed = { clearPendingNotification() },
                            darkMode = darkTheme,
                            onDarkModeChange = onDarkModeChange,
                        )
                    } else {
                        authManager?.let { manager ->
                            CognitoGate(
                                authManager = manager,
                                activity = this@MainActivity,
                                snapshotCache = snapshotCache,
                                pendingInviteCode = pendingInviteCode,
                                onInviteCodeConsumed = { clearPendingInvite() },
                                pendingNotificationTarget = pendingNotificationTarget,
                                onNotificationConsumed = { clearPendingNotification() },
                                darkMode = darkTheme,
                                onDarkModeChange = onDarkModeChange,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingInviteCode = inviteCodeFromIntent(intent)
        pendingNotificationTarget = NotificationTarget.fromIntent(intent)
    }

    private fun clearPendingNotification() {
        pendingNotificationTarget = null
        NotificationTarget.clearExtras(intent)
    }

    private fun clearPendingInvite() {
        pendingInviteCode = null
        intent?.let { current -> current.data = null }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_INVITE, pendingInviteCode)
    }

    private fun inviteCodeFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (data.scheme != "com.flo.mediaclub" || data.host != "join") return null
        return data.getQueryParameter("code")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun createNotificationsChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            "mediaclub",
            "Club notifications",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Club activity and meeting notifications"
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        authManager?.dispose()
        authManager = null
        super.onDestroy()
    }

    private companion object {
        const val KEY_PENDING_INVITE = "pending_invite_code"
    }
}

@Composable
private fun CognitoGate(
    authManager: AuthManager,
    activity: MainActivity,
    snapshotCache: SnapshotCache,
    pendingInviteCode: String?,
    onInviteCodeConsumed: () -> Unit,
    pendingNotificationTarget: NotificationTarget? = null,
    onNotificationConsumed: () -> Unit = {},
    darkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        authManager.handleAuthorizationResult(result.data)
    }

    val launchSignIn: () -> Unit = {
        val intent = authManager.createAuthorizationIntent()
        if (intent != null) {
            runCatching { launcher.launch(intent) }
                .onFailure { authManager.reportLaunchFailure() }
        }
    }

    val state = authManager.uiState
    LaunchedEffect(state) {
        if (state == AuthUiState.SignedOut) {
            snapshotCache.clear()
            if (PushRegistrationStore.get(activity) != null) {
                PushRegistrationStore.invalidate(activity)
            } else {
                PushRegistrationStore.retryPendingInvalidation(activity)
            }
        }
    }
    when (state) {
        AuthUiState.SignedIn -> {
            val clubsRepository = remember {
                HttpClubsRepository(
                    baseUrl = BuildConfig.API_BASE_URL,
                    auth = authManager,
                    cache = snapshotCache,
                )
            }
            val personalLibraryRepository = remember {
                HttpPersonalLibraryRepository(
                    baseUrl = BuildConfig.API_BASE_URL,
                    auth = authManager,
                    cache = snapshotCache,
                )
            }
            val notificationsRepository = remember {
                HttpNotificationsRepository(
                    baseUrl = BuildConfig.API_BASE_URL,
                    auth = authManager,
                    cache = snapshotCache,
                )
            }
            MediaClub(
                clubsRepository = clubsRepository,
                personalLibraryRepository = personalLibraryRepository,
                notificationsRepository = notificationsRepository,
                clubRepositoryFactory = { clubId ->
                    HttpClubRepository(
                        baseUrl = BuildConfig.API_BASE_URL,
                        clubId = clubId,
                        auth = authManager,
                        cache = snapshotCache,
                    )
                },
                onSignOut = {
                    snapshotCache.clear()
                    val pushFid = PushRegistrationStore.get(activity)
                    // Invalidate and unregister FCM locally immediately so a slow or
                    // failed server removal cannot leave this signed-out device receiving pushes.
                    PushRegistrationStore.invalidate(activity)
                    if (pushFid != null) {
                        notificationsRepository.unregisterDeviceToken(pushFid) {
                            authManager.signOut(activity)
                        }
                    } else {
                        authManager.signOut(activity)
                    }
                },
                pendingInviteCode = pendingInviteCode,
                onInviteCodeConsumed = onInviteCodeConsumed,
                pendingNotificationTarget = pendingNotificationTarget,
                onNotificationConsumed = onNotificationConsumed,
                darkMode = darkMode,
                onDarkModeChange = onDarkModeChange,
            )
        }
        AuthUiState.NeedsUsername -> UsernameScreen(
            onSubmit = { username -> authManager.setUsername(username) },
            onSignOut = { authManager.signOut(activity) },
        )
        else -> {
            val code = pendingInviteCode
            if (code != null) {
                PublicInviteGate(
                    code = code,
                    state = state,
                    onSignIn = launchSignIn,
                )
            } else {
                SignInScreen(state = state, onSignIn = launchSignIn)
            }
        }
    }
}

@Composable
private fun PublicInviteGate(
    code: String,
    state: AuthUiState,
    onSignIn: () -> Unit,
) {
    val repository = remember { HttpPublicClubRepository(BuildConfig.API_BASE_URL) }
    var result by remember(code) { mutableStateOf<Result<PublicClub>?>(null) }

    LaunchedEffect(code) {
        result = null
        repository.loadInvite(code) { loaded -> result = loaded }
    }

    val loaded = result
    if (loaded == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator()
                Text("Loading public club preview...")
            }
        }
    } else {
        loaded.fold(
            onSuccess = { preview ->
                PublicClubScreen(
                    preview = preview,
                    signingIn = state == AuthUiState.SigningIn,
                    signInError = (state as? AuthUiState.Error)?.message,
                    onSignIn = onSignIn,
                )
            },
            onFailure = {
                SignInScreen(state = state, onSignIn = onSignIn)
            },
        )
    }
}

/** Registers the current Firebase Installation ID (FID) and forwards FID changes while signed in. */
@Composable
private fun PushRegistrationEffect(repository: NotificationsRepository) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    val handler = remember(repository) { { fid: String -> repository.registerDeviceToken(fid) } }
    DisposableEffect(repository) {
        PushRegistrationBridge.attach(handler)
        onDispose { PushRegistrationBridge.detach(handler) }
    }
    LaunchedEffect(Unit) {
        if (NotificationPermission.shouldPromptOnSignIn(context)) {
            NotificationPermission.markPrompted(context)
            runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    LaunchedEffect(repository) {
        PushRegistrationStore.get(context)?.let { repository.registerDeviceToken(it) }
        runCatching {
            val messaging = FirebaseMessaging.getInstance()
            messaging.setAutoInitEnabled(true)
            messaging.register()
        }
    }
}

/**
 * Android 17+ blocks local-network traffic for apps targeting API 37 until the
 * runtime permission is granted. Debug builds request it before hitting the
 * local backend; release builds skip the gate.
 */
@Composable
private fun LocalNetworkGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isDebuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    if (!isDebuggable || Build.VERSION.SDK_INT < 37) {
        content()
        return
    }

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { allowed ->
        granted = allowed
        denied = !allowed
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    when {
        granted -> content()
        denied -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Local network access is needed to reach the club server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(
                    onClick = {
                        denied = false
                        launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    },
                ) {
                    Text("Retry")
                }
            }
        }
        else -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    }
}

@Composable
fun MediaClub(
    clubsRepository: ClubsRepository,
    clubRepositoryFactory: (String) -> ClubRepository,
    modifier: Modifier = Modifier,
    personalLibraryRepository: PersonalLibraryRepository? = null,
    notificationsRepository: NotificationsRepository? = null,
    onSignOut: (() -> Unit)? = null,
    pendingInviteCode: String? = null,
    onInviteCodeConsumed: (() -> Unit)? = null,
    pendingNotificationTarget: NotificationTarget? = null,
    onNotificationConsumed: (() -> Unit)? = null,
    darkMode: Boolean = isSystemInDarkTheme(),
    onDarkModeChange: ((Boolean) -> Unit)? = null,
) {
    var openedClubId by rememberSaveable { mutableStateOf("") }
    var libraryView by rememberSaveable { mutableStateOf(LibraryView.ONGOING) }
    var selectedBookId by rememberSaveable { mutableStateOf("") }
    var showingMeetings by rememberSaveable { mutableStateOf(false) }
    var showingSettings by rememberSaveable { mutableStateOf(false) }
    var showingNotifications by rememberSaveable { mutableStateOf(false) }
    var showingNotificationPreferences by rememberSaveable { mutableStateOf(false) }
    var departedClubId by rememberSaveable { mutableStateOf("") }
    var showingClubList by rememberSaveable { mutableStateOf(false) }
    var showingPersonalLibrary by rememberSaveable { mutableStateOf(false) }
    var selectedPersonalMediaId by rememberSaveable { mutableStateOf("") }
    var personalLibraryView by rememberSaveable { mutableStateOf(LibraryView.ONGOING) }
    var personalActivityOrder by rememberSaveable { mutableStateOf("") }
    var clubActivityOrderClubId by rememberSaveable { mutableStateOf("") }
    var clubActivityOrder by rememberSaveable { mutableStateOf("") }
    var showingHomeSettings by rememberSaveable { mutableStateOf(false) }
    var showingHomeNotificationPreferences by rememberSaveable { mutableStateOf(false) }
    var joiningInvite by remember { mutableStateOf(false) }
    var joinInviteError by remember { mutableStateOf<String?>(null) }
    var joinInviteNotice by remember { mutableStateOf<String?>(null) }

    // With a single club, open it directly (keeps the local dev book-club flow).
    // With several clubs, show the picker; with none, show the create empty state.
    // A club just left is excluded so the picker shows while my-clubs refreshes.
    val activeClubId = if (
        showingClubList ||
        showingHomeSettings ||
        showingHomeNotificationPreferences
    ) {
        ""
    } else {
        openedClubId.ifEmpty {
            clubsRepository.clubs.singleOrNull()
                ?.takeIf { it.id != departedClubId }
                ?.id.orEmpty()
        }
    }
    val activeRepository = remember(activeClubId) {
        if (activeClubId.isEmpty()) null else clubRepositoryFactory(activeClubId)
    }
    val closePersonalLibrary = {
        showingPersonalLibrary = false
        selectedPersonalMediaId = ""
        showingHomeSettings = false
        showingHomeNotificationPreferences = false
        activeRepository?.refresh()
        clubsRepository.refresh()
    }
    val closeSettings = {
        showingSettings = false
        activeRepository?.refresh()
        clubsRepository.refresh()
    }
    val showClubList = {
        showingClubList = true
        openedClubId = ""
        selectedBookId = ""
        showingMeetings = false
        showingSettings = false
        showingNotifications = false
        showingNotificationPreferences = false
    }

    LaunchedEffect(activeClubId) {
        if (activeClubId.isNotEmpty()) notificationsRepository?.refresh()
    }
    if (notificationsRepository != null) {
        PushRegistrationEffect(notificationsRepository)
    }

    LaunchedEffect(pendingInviteCode) {
        val code = pendingInviteCode ?: return@LaunchedEffect
        joiningInvite = true
        joinInviteError = null
        clubsRepository.joinClub(code) { result ->
            joiningInvite = false
            result.onSuccess { joined ->
                val club = joined.club
                if (joined.status == JoinStatus.JOINED && club != null) {
                    departedClubId = ""
                    showingClubList = false
                    openedClubId = club.id
                    selectedBookId = ""
                    showingMeetings = false
                    showingSettings = false
                    showingNotifications = false
                    showingNotificationPreferences = false
                    showingPersonalLibrary = false
                    selectedPersonalMediaId = ""
                    showingHomeSettings = false
                    showingHomeNotificationPreferences = false
                } else {
                    showingClubList = true
                    showingHomeSettings = false
                    showingHomeNotificationPreferences = false
                    joinInviteNotice = when (joined.status) {
                        JoinStatus.REQUESTED ->
                            "Your join request was sent. The club owner must approve it before you join."
                        JoinStatus.PENDING ->
                            "You already have a pending join request for this club."
                        JoinStatus.JOINED -> "Joined the club."
                    }
                }
            }.onFailure { error ->
                joinInviteError = error.message ?: "Could not join the club."
            }
            onInviteCodeConsumed?.invoke()
        }
    }

    LaunchedEffect(pendingNotificationTarget) {
        val target = pendingNotificationTarget ?: return@LaunchedEffect
        departedClubId = ""
        showingClubList = false
        showingSettings = false
        showingNotifications = false
        showingNotificationPreferences = false
        showingPersonalLibrary = false
        selectedPersonalMediaId = ""
        showingHomeSettings = false
        showingHomeNotificationPreferences = false
        openedClubId = target.clubId
        showingMeetings = target.opensMeetings
        selectedBookId = if (target.opensMeetings) "" else target.bookId.orEmpty()
        val notificationId = target.notificationId
        if (notificationId != null) {
            notificationsRepository?.markRead(notificationId)
        } else {
            notificationsRepository?.refresh()
        }
        onNotificationConsumed?.invoke()
    }

    BackHandler(
        enabled = showingPersonalLibrary && selectedPersonalMediaId.isNotEmpty() &&
            !showingHomeSettings && !showingHomeNotificationPreferences,
    ) {
        selectedPersonalMediaId = ""
    }
    BackHandler(
        enabled = showingPersonalLibrary && selectedPersonalMediaId.isEmpty() &&
            !showingHomeSettings && !showingHomeNotificationPreferences,
    ) {
        closePersonalLibrary()
    }
    BackHandler(enabled = !showingPersonalLibrary && selectedBookId.isNotEmpty()) {
        selectedBookId = ""
    }
    BackHandler(enabled = !showingPersonalLibrary && selectedBookId.isEmpty() && showingMeetings) {
        showingMeetings = false
    }
    BackHandler(
        enabled = !showingPersonalLibrary && selectedBookId.isEmpty() &&
            !showingMeetings && showingSettings,
    ) {
        closeSettings()
    }
    BackHandler(
        enabled = !showingPersonalLibrary && selectedBookId.isEmpty() &&
            !showingMeetings && !showingSettings && showingNotificationPreferences,
    ) {
        showingNotificationPreferences = false
    }
    BackHandler(
        enabled = !showingPersonalLibrary && selectedBookId.isEmpty() &&
            !showingMeetings && !showingSettings && !showingNotificationPreferences &&
            showingNotifications,
    ) {
        showingNotifications = false
    }
    BackHandler(
        enabled = showingHomeNotificationPreferences && notificationsRepository != null,
    ) {
        showingHomeNotificationPreferences = false
    }
    BackHandler(
        enabled = showingHomeSettings && !showingHomeNotificationPreferences,
    ) {
        showingHomeSettings = false
    }
    BackHandler(
        enabled = activeClubId.isNotEmpty() &&
            selectedBookId.isEmpty() &&
            !showingPersonalLibrary &&
            !showingMeetings &&
            !showingSettings &&
            !showingNotifications &&
            !showingNotificationPreferences,
    ) {
        showClubList()
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (showingPersonalLibrary && personalLibraryRepository != null) {
            when {
                showingHomeNotificationPreferences && notificationsRepository != null -> {
                    NotificationPreferencesScreen(
                        repository = notificationsRepository,
                        onBack = { showingHomeNotificationPreferences = false },
                    )
                }
                showingHomeSettings -> {
                    HomeSettingsScreen(
                        onBack = { showingHomeSettings = false },
                        onSignOut = onSignOut,
                        onOpenNotificationPreferences = notificationsRepository?.let {
                            { showingHomeNotificationPreferences = true }
                        },
                        darkMode = darkMode,
                        onDarkModeChange = onDarkModeChange,
                        personalLibrary = personalLibraryRepository,
                    )
                }
                selectedPersonalMediaId.isNotEmpty() -> {
                    PersonalItemDetailScreen(
                        repository = personalLibraryRepository,
                        mediaId = selectedPersonalMediaId,
                        onBack = { selectedPersonalMediaId = "" },
                    )
                }
                else -> {
                    PersonalLibraryScreen(
                        repository = personalLibraryRepository,
                        onBack = closePersonalLibrary,
                        onSettings = { showingHomeSettings = true },
                        onItemClick = { selectedPersonalMediaId = it },
                        initialView = personalLibraryView,
                        onViewChange = { personalLibraryView = it },
                        initialActivityOrder = decodeActivityOrder(personalActivityOrder),
                        onActivityOrderChange = {
                            personalActivityOrder = encodeActivityOrder(it)
                        },
                    )
                }
            }
        } else if (activeClubId.isEmpty()) {
            when {
                showingHomeNotificationPreferences && notificationsRepository != null -> {
                    NotificationPreferencesScreen(
                        repository = notificationsRepository,
                        onBack = { showingHomeNotificationPreferences = false },
                    )
                }
                showingHomeSettings -> {
                    HomeSettingsScreen(
                        onBack = { showingHomeSettings = false },
                        onSignOut = onSignOut,
                        onOpenNotificationPreferences = notificationsRepository?.let {
                            { showingHomeNotificationPreferences = true }
                        },
                        darkMode = darkMode,
                        onDarkModeChange = onDarkModeChange,
                        personalLibrary = personalLibraryRepository,
                    )
                }
                else -> {
                    ClubsScreen(
                        repository = clubsRepository,
                        onOpenClub = {
                            departedClubId = ""
                            showingClubList = false
                            showingSettings = false
                            showingNotifications = false
                            showingNotificationPreferences = false
                            showingHomeSettings = false
                            showingHomeNotificationPreferences = false
                            openedClubId = it
                        },
                        onPersonalLibrary = personalLibraryRepository?.let {
                            { showingPersonalLibrary = true }
                        },
                        onSettings = { showingHomeSettings = true },
                    )
                }
            }
        } else {
            val repository = activeRepository ?: clubRepositoryFactory(activeClubId)
            when {
                selectedBookId.isNotEmpty() -> {
                    ItemDetailScreen(
                        repository = repository,
                        bookId = selectedBookId,
                        onBack = { selectedBookId = "" },
                        personalLibrary = personalLibraryRepository,
                        onMemberDataChanged = {
                            repository.refresh()
                            clubsRepository.refresh()
                        },
                        notificationsRepository = notificationsRepository,
                    )
                }
                showingMeetings -> {
                    MeetingsScreen(
                        repository = repository,
                        onBack = { showingMeetings = false },
                    )
                }
                showingNotificationPreferences && notificationsRepository != null -> {
                    NotificationPreferencesScreen(
                        repository = notificationsRepository,
                        onBack = { showingNotificationPreferences = false },
                    )
                }
                showingNotifications && notificationsRepository != null -> {
                    NotificationsScreen(
                        repository = notificationsRepository,
                        onBack = { showingNotifications = false },
                        onOpenPreferences = { showingNotificationPreferences = true },
                    )
                }
                showingSettings -> {
                    ClubSettingsScreen(
                        repository = repository,
                        onBack = closeSettings,
                        onLeft = {
                            departedClubId = activeClubId
                            showingClubList = false
                            openedClubId = ""
                            selectedBookId = ""
                            showingMeetings = false
                            showingSettings = false
                            showingNotifications = false
                            showingNotificationPreferences = false
                            clubsRepository.refresh()
                        },
                        onClubDeleted = {
                            showingSettings = false
                            departedClubId = activeClubId
                            showingClubList = false
                            openedClubId = ""
                            selectedBookId = ""
                            showingMeetings = false
                            showingNotifications = false
                            showingNotificationPreferences = false
                            clubsRepository.refresh()
                        },
                        onSignOut = onSignOut,
                    )
                }
                else -> {
                    LibraryScreen(
                        repository = repository,
                        onBookClick = { selectedBookId = it },
                        libraryView = libraryView,
                        onLibraryViewChange = { libraryView = it },
                        onBackToClubs = showClubList,
                        onMeetings = {
                            showingNotifications = false
                            showingNotificationPreferences = false
                            showingMeetings = true
                        },
                        onSettings = {
                            showingNotifications = false
                            showingNotificationPreferences = false
                            showingSettings = true
                        },
                        notificationsRepository = notificationsRepository,
                        onNotifications = notificationsRepository?.let {
                            {
                                selectedBookId = ""
                                showingMeetings = false
                                showingSettings = false
                                showingNotifications = true
                                showingNotificationPreferences = false
                            }
                        },
                        initialActivityOrder = if (clubActivityOrderClubId == activeClubId) {
                            decodeActivityOrder(clubActivityOrder)
                        } else {
                            emptyList()
                        },
                        onActivityOrderChange = { order ->
                            clubActivityOrderClubId = activeClubId
                            clubActivityOrder = encodeActivityOrder(order)
                        },
                    )
                }
            }
        }
    }

    if (joiningInvite) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Joining club") },
            text = { Text("Redeeming your invite code...") },
            confirmButton = {},
        )
    }

    joinInviteNotice?.let { message ->
        AlertDialog(
            onDismissRequest = { joinInviteNotice = null },
            title = { Text("Join request") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { joinInviteNotice = null }) {
                    Text("OK")
                }
            },
        )
    }

    joinInviteError?.let { message ->
        AlertDialog(
            onDismissRequest = { joinInviteError = null },
            title = { Text("Could not join") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { joinInviteError = null }) {
                    Text("OK")
                }
            },
        )
    }
}

private fun encodeActivityOrder(order: List<String>): String = order.joinToString("\n")

private fun decodeActivityOrder(raw: String): List<String> =
    if (raw.isEmpty()) emptyList() else raw.split('\n').filter { it.isNotBlank() }

@Preview(showBackground = true)
@Composable
fun Preview() {
    MediaClubTheme {
        val clubsRepository = remember {
            InMemoryClubsRepository(listOf(Club("book-club", "Book Club")))
        }
        val clubRepository = remember { InMemoryClubRepository.seeded() }
        val personalLibraryRepository = remember { InMemoryPersonalLibraryRepository.seeded() }
        MediaClub(
            clubsRepository = clubsRepository,
            clubRepositoryFactory = { clubRepository },
            personalLibraryRepository = personalLibraryRepository,
        )
    }
}
