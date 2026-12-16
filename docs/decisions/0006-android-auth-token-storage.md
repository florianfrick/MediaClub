# Android auth and token storage

## Decision

- Use AppAuth (`net.openid:appauth`) with Android Custom Tabs
  (`androidx.browser`) for Cognito Managed Login: OAuth2 authorization code
  with PKCE (S256), public client, scopes `openid email profile`, redirect
  `com.flo.mediaclub://callback`.
- Persist the AppAuth `AuthState` JSON (access, refresh, and ID tokens plus the
  last authorization/token responses) in app-private `SharedPreferences`
  (`mediaclub_auth`). This is the AppAuth state store choice; tokens are not
  copied into the Android Keystore. `mediaclub_auth.xml` is excluded from
  Android Auto Backup and device-to-device transfer via `backup_rules.xml` and
  `data_extraction_rules.xml`, so token copies do not leave the device.
- Access tokens are sent as `Authorization: Bearer <token>`. On a 401 the
  repository forces one refresh through AppAuth and retries once; if the retry
  still fails or refresh fails, local state is cleared and the UI returns to
  sign-in. Sign-out clears local state and best-effort opens the Cognito logout
  endpoint to end the browser session.
- API base URL, Cognito domain, client ID, redirect URI, club ID, and dev auth
  mode come from Gradle build config (Gradle properties or environment
  variables), not hardcoded secrets.
- Debug builds default to the local dev path (`http://10.0.2.2:8080` +
  `X-Dev-User-Id: alex`) and can opt into Cognito with
  `-Pmediaclub.authMode=cognito` plus Cognito properties. Release builds are
  always Cognito, reject non-HTTPS API URLs, disable cleartext traffic, and
  never send a dev header. Release also requires non-empty HTTPS API and
  Cognito values: `:app:verifyReleaseConfig` fails fast when they are missing,
  while the release variant still compiles without environment-specific values
  so a fresh checkout can run `.\gradlew.bat build`; an unconfigured release app
  shows an explicit configuration error at sign-in.

## Why

AppAuth plus Custom Tabs avoids an embedded WebView and keeps the token
exchange/PKCE handling in a maintained library. The authorized dependency set
for this slice did not include an encrypted-preferences library, and AppAuth's
serialized `AuthState` in app-private storage is the library's standard state
store; refresh tokens are short-lived and revocable in Cognito. Moving to a
Keystore-backed store later is an internal swap behind `TokenStore`.

## Rules out

- Embedded WebView login or custom password forms.
- Committing client secrets or environment-specific API/Cognito values.
- Sending `X-Dev-User-Id` or cleartext traffic in release builds.
- Storing tokens in world-readable storage or logs.
- Backing up or transferring auth tokens off the device.
