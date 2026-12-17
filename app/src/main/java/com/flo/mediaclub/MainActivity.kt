package com.flo.mediaclub

import android.Manifest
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.flo.mediaclub.auth.AuthConfig
import com.flo.mediaclub.auth.AuthManager
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.data.Club
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubsRepository
import com.flo.mediaclub.data.DevApiAuth
import com.flo.mediaclub.data.HttpClubRepository
import com.flo.mediaclub.data.HttpClubsRepository
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.InMemoryClubsRepository
import com.flo.mediaclub.ui.ClubsScreen
import com.flo.mediaclub.ui.ItemDetailScreen
import com.flo.mediaclub.ui.LibraryScreen
import com.flo.mediaclub.ui.SignInScreen
import com.flo.mediaclub.ui.theme.MediaClubTheme

class MainActivity : ComponentActivity() {
    private var authManager: AuthManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Debug builds default to the local dev stub; release is always Cognito.
        // Gate on DEBUG as well so a release build can never use the dev header.
        val useDevAuth = BuildConfig.DEBUG && BuildConfig.AUTH_MODE == "dev"
        if (!useDevAuth) {
            authManager = AuthManager(applicationContext, AuthConfig.fromBuildConfig())
        }
        setContent {
            MediaClubTheme {
                LocalNetworkGate {
                    if (useDevAuth) {
                        val auth = remember { DevApiAuth(BuildConfig.DEV_USER_ID) }
                        val clubsRepository = remember {
                            HttpClubsRepository(
                                baseUrl = BuildConfig.API_BASE_URL,
                                auth = auth,
                            )
                        }
                        MediaClub(
                            clubsRepository = clubsRepository,
                            clubRepositoryFactory = { clubId ->
                                HttpClubRepository(
                                    baseUrl = BuildConfig.API_BASE_URL,
                                    clubId = clubId,
                                    auth = auth,
                                )
                            },
                        )
                    } else {
                        authManager?.let { manager ->
                            CognitoGate(authManager = manager, activity = this@MainActivity)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        authManager?.dispose()
        authManager = null
        super.onDestroy()
    }
}

@Composable
private fun CognitoGate(
    authManager: AuthManager,
    activity: MainActivity,
) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        authManager.handleAuthorizationResult(result.data)
    }

    when (val state = authManager.uiState) {
        AuthUiState.SignedIn -> {
            val clubsRepository = remember {
                HttpClubsRepository(
                    baseUrl = BuildConfig.API_BASE_URL,
                    auth = authManager,
                )
            }
            MediaClub(
                clubsRepository = clubsRepository,
                clubRepositoryFactory = { clubId ->
                    HttpClubRepository(
                        baseUrl = BuildConfig.API_BASE_URL,
                        clubId = clubId,
                        auth = authManager,
                    )
                },
                onSignOut = { authManager.signOut(activity) },
            )
        }
        else -> SignInScreen(
            state = state,
            onSignIn = {
                val intent = authManager.createAuthorizationIntent()
                if (intent != null) {
                    runCatching { launcher.launch(intent) }
                        .onFailure { authManager.reportLaunchFailure() }
                }
            },
        )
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
    onSignOut: (() -> Unit)? = null,
) {
    var openedClubId by rememberSaveable { mutableStateOf("") }
    var selectedBookId by rememberSaveable { mutableStateOf("") }

    // With a single club, open it directly (keeps the local dev book-club flow).
    // With several clubs, show the picker; with none, show the create empty state.
    val activeClubId = openedClubId.ifEmpty {
        clubsRepository.clubs.singleOrNull()?.id.orEmpty()
    }

    BackHandler(enabled = selectedBookId.isNotEmpty()) {
        selectedBookId = ""
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (activeClubId.isEmpty()) {
            ClubsScreen(
                repository = clubsRepository,
                onOpenClub = { openedClubId = it },
                onSignOut = onSignOut,
            )
        } else {
            val repository = remember(activeClubId) { clubRepositoryFactory(activeClubId) }
            if (selectedBookId.isEmpty()) {
                LibraryScreen(
                    repository = repository,
                    onBookClick = { selectedBookId = it },
                    onSignOut = onSignOut,
                )
            } else {
                ItemDetailScreen(
                    repository = repository,
                    bookId = selectedBookId,
                    onBack = { selectedBookId = "" },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun Preview() {
    MediaClubTheme {
        val clubsRepository = remember {
            InMemoryClubsRepository(listOf(Club("book-club", "Book Club")))
        }
        val clubRepository = remember { InMemoryClubRepository.seeded() }
        MediaClub(
            clubsRepository = clubsRepository,
            clubRepositoryFactory = { clubRepository },
        )
    }
}
