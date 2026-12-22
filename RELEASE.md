# Releasing Media Club

This is the Android release checklist for Media Club. Release builds talk to the
deployed AWS stack over HTTPS and use Cognito sign-in only.

## Signing setup

Release APKs are signed with a private release keystore. Keep the keystore and
its passwords out of git; losing the keystore means you cannot publish updates
that install over existing releases.

The build reads signing values from, in order of precedence:

1. Gradle properties / `-P` arguments (or `~/.gradle/gradle.properties`):
   `mediaclub.releaseStoreFile`, `mediaclub.releaseStorePassword`,
   `mediaclub.releaseKeyAlias`, `mediaclub.releaseKeyPassword`.
2. Environment variables: `MEDIACLUB_RELEASE_STORE_FILE`,
   `MEDIACLUB_RELEASE_STORE_PASSWORD`, `MEDIACLUB_RELEASE_KEY_ALIAS`,
   `MEDIACLUB_RELEASE_KEY_PASSWORD`.
3. A git-ignored root `keystore.properties`:

```properties
storeFile=mediaclub-release.jks
storePassword=...
keyAlias=mediaclub
keyPassword=...
```

`storeFile` is resolved from the repository root.

A local `mediaclub-release.jks` and `keystore.properties` are already created
for this machine (both ignored by `.gitignore`). **Back them up somewhere safe
now.** If you ever need to create a replacement keystore:

```powershell
keytool -genkeypair -v -keystore mediaclub-release.jks -alias mediaclub `
  -keyalg RSA -keysize 4096 -validity 10000
```

To support a new signing setup without committing secrets, recreate
`keystore.properties` or set the environment/Gradle properties on CI and on any
machine that publishes releases.

## Releasing a new version

1. **Bump the version** in `app/build.gradle.kts`:

   ```kotlin
   versionCode = 2        // always increase for a new upload/install-over update
   versionName = "1.1"    // shown bottom-right on the My Clubs screen
   ```

2. **Run checks** from the repository root:

   ```powershell
   .\gradlew.bat build
   .\gradlew.bat :app:connectedDebugAndroidTest
   npm --prefix infra test
   ```

3. **Build the signed release APK** using the deployed stack values (stack
   outputs `ApiBaseUrl`, `CognitoDomain`, `UserPoolClientId`):

   ```powershell
   .\gradlew.bat :app:verifyReleaseConfig :app:assembleRelease `
     "-Pmediaclub.apiBaseUrl=https://<api-id>.execute-api.us-east-1.amazonaws.com" `
     "-Pmediaclub.cognitoDomain=https://<cognito-domain-prefix>.auth.us-east-1.amazoncognito.com" `
     "-Pmediaclub.cognitoClientId=<user-pool-client-id>"
   ```

   Output: `app/build/outputs/apk/release/app-release.apk` (signed). If the
   signing properties are missing, `verifyReleaseConfig` fails and the release
   APK is unsigned.

4. **Verify the signature and version**:

   ```powershell
   & "$env:ANDROID_HOME\build-tools\<version>\apksigner.bat" verify `
     --verbose --print-certs app\build\outputs\apk\release\app-release.apk
   ```

5. **If backend/infra changed**, redeploy first (`README.md` has the CDK
   commands: stage with `:backend:buildLambdaArtifact`, then `npx cdk deploy`
   with owner confirmation, then run the Lambda smoke tests).

6. **Publish on GitHub Releases**:

   ```powershell
   gh release create v1.1 app/build/outputs/apk/release/app-release.apk `
     --title "Media Club v1.1" --notes "What changed..."
   ```

   Or create the release in GitHub's web UI and attach the APK. Use a tag
   matching the version and upload the signed `app-release.apk` as a release
   asset (for example `mediaclub-1.1.apk`).

## Installing on a phone (alpha testers)

1. Open the GitHub Releases page on the phone's browser and open the latest
   release. (If the repository is private, the tester must be a collaborator
   and signed in to GitHub.)
2. Tap the `.apk` asset to download it.
3. Open the downloaded APK from the browser notification or Files app.
4. If Android asks, allow **Install unknown apps** for the browser/Files app,
   then tap **Install**.
5. For the next release, download and install the new APK over the old one;
   Android keeps app data. Updates require the same signing key and a higher
   `versionCode`.

Play Store publishing is not configured yet; releases are side-loaded APKs.
Debug builds are signed with the debug key and cannot update over a release
install (and vice versa), so uninstall one before switching.
