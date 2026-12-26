import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

fun configuredValue(gradleProperty: String, envName: String, default: String): String =
    providers.gradleProperty(gradleProperty).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.environmentVariable(envName).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: default

fun String.asBuildConfigString(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Non-secret client configuration comes from Gradle properties or environment,
// never from committed secrets. Cognito secrets stay in SSM for the backend.
val cognitoDomain = configuredValue("mediaclub.cognitoDomain", "MEDIACLUB_COGNITO_DOMAIN", "")
val cognitoClientId = configuredValue("mediaclub.cognitoClientId", "MEDIACLUB_COGNITO_CLIENT_ID", "")
val cognitoRedirectUri = configuredValue(
    "mediaclub.cognitoRedirectUri",
    "MEDIACLUB_COGNITO_REDIRECT_URI",
    "com.flo.mediaclub://callback",
)
val debugApiBaseUrl = configuredValue(
    "mediaclub.debugApiBaseUrl",
    "MEDIACLUB_DEBUG_API_BASE_URL",
    "http://10.0.2.2:8080",
)
val debugAuthMode = configuredValue("mediaclub.authMode", "MEDIACLUB_AUTH_MODE", "dev")
val devUserId = configuredValue("mediaclub.devUserId", "MEDIACLUB_DEV_USER_ID", "alex")
val releaseApiBaseUrl = configuredValue("mediaclub.apiBaseUrl", "MEDIACLUB_API_BASE_URL", "")

// Signing secrets live only in Gradle properties, environment variables, or
// the git-ignored root keystore.properties (see RELEASE.md).
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
fun signingValue(gradleProperty: String, envName: String, fileKey: String): String =
    configuredValue(
        gradleProperty,
        envName,
        (keystoreProperties.getProperty(fileKey) ?: "").trim(),
    )

val releaseStoreFile =
    signingValue("mediaclub.releaseStoreFile", "MEDIACLUB_RELEASE_STORE_FILE", "storeFile")
val releaseStorePassword =
    signingValue("mediaclub.releaseStorePassword", "MEDIACLUB_RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias =
    signingValue("mediaclub.releaseKeyAlias", "MEDIACLUB_RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword =
    signingValue("mediaclub.releaseKeyPassword", "MEDIACLUB_RELEASE_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { it.isNotBlank() }

fun releaseConfigErrors(): List<String> {
    val errors = mutableListOf<String>()
    when {
        releaseApiBaseUrl.isBlank() ->
            errors += "mediaclub.apiBaseUrl / MEDIACLUB_API_BASE_URL is required for release builds."
        !releaseApiBaseUrl.startsWith("https://") ->
            errors += "Release API base URL must use HTTPS (mediaclub.apiBaseUrl / MEDIACLUB_API_BASE_URL)."
    }
    when {
        cognitoDomain.isBlank() ->
            errors += "mediaclub.cognitoDomain / MEDIACLUB_COGNITO_DOMAIN is required for release builds."
        !cognitoDomain.startsWith("https://") ->
            errors += "Cognito domain must use HTTPS (mediaclub.cognitoDomain / MEDIACLUB_COGNITO_DOMAIN)."
    }
    if (cognitoClientId.isBlank()) {
        errors += "mediaclub.cognitoClientId / MEDIACLUB_COGNITO_CLIENT_ID is required for release builds."
    }
    val missingSigning = buildList {
        if (releaseStoreFile.isBlank()) add("mediaclub.releaseStoreFile / MEDIACLUB_RELEASE_STORE_FILE (storeFile)")
        if (releaseStorePassword.isBlank()) add("mediaclub.releaseStorePassword / MEDIACLUB_RELEASE_STORE_PASSWORD (storePassword)")
        if (releaseKeyAlias.isBlank()) add("mediaclub.releaseKeyAlias / MEDIACLUB_RELEASE_KEY_ALIAS (keyAlias)")
        if (releaseKeyPassword.isBlank()) add("mediaclub.releaseKeyPassword / MEDIACLUB_RELEASE_KEY_PASSWORD (keyPassword)")
    }
    if (missingSigning.isNotEmpty()) {
        errors += "Release signing is missing: ${missingSigning.joinToString(", ")}. " +
            "Set Gradle properties/env vars or a git-ignored root keystore.properties (see RELEASE.md)."
    } else if (!rootProject.file(releaseStoreFile).isFile) {
        errors += "Release keystore file not found: $releaseStoreFile (see RELEASE.md)."
    }
    return errors
}

android {
    namespace = "com.flo.mediaclub"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.flo.mediaclub"
        minSdk = 26
        targetSdk = 37
        versionCode = 11
        versionName = "1.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            val authMode = if (debugAuthMode.equals("cognito", ignoreCase = true)) "cognito" else "dev"
            buildConfigField("String", "API_BASE_URL", debugApiBaseUrl.asBuildConfigString())
            buildConfigField("String", "AUTH_MODE", authMode.asBuildConfigString())
            buildConfigField("String", "COGNITO_DOMAIN", cognitoDomain.asBuildConfigString())
            buildConfigField("String", "COGNITO_CLIENT_ID", cognitoClientId.asBuildConfigString())
            buildConfigField("String", "COGNITO_REDIRECT_URI", cognitoRedirectUri.asBuildConfigString())
            buildConfigField("String", "DEV_USER_ID", devUserId.asBuildConfigString())
        }
        release {
            if (releaseApiBaseUrl.isNotEmpty() && !releaseApiBaseUrl.startsWith("https://")) {
                throw GradleException(
                    "Release API base URL must use HTTPS (mediaclub.apiBaseUrl / MEDIACLUB_API_BASE_URL).",
                )
            }
            buildConfigField("String", "API_BASE_URL", releaseApiBaseUrl.asBuildConfigString())
            // Release is Cognito-only: never sends X-Dev-User-Id or cleartext traffic.
            buildConfigField("String", "AUTH_MODE", "\"cognito\"")
            buildConfigField("String", "COGNITO_DOMAIN", cognitoDomain.asBuildConfigString())
            buildConfigField("String", "COGNITO_CLIENT_ID", cognitoClientId.asBuildConfigString())
            buildConfigField("String", "COGNITO_REDIRECT_URI", cognitoRedirectUri.asBuildConfigString())
            buildConfigField("String", "DEV_USER_ID", "\"\"")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

tasks.register("verifyReleaseConfig") {
    group = "verification"
    description = "Fails when required release API/Cognito configuration is missing or not HTTPS"
    // Capture plain strings so the task action is configuration-cache compatible.
    val errors = releaseConfigErrors()
    doLast {
        if (errors.isNotEmpty()) {
            throw GradleException(
                "Release build configuration is incomplete:\n - " + errors.joinToString("\n - "),
            )
        }
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.appauth)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
