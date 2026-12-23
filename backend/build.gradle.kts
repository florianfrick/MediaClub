import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

application {
    mainClass.set("com.flo.mediaclub.backend.LocalServerKt")
}

dependencies {
    implementation(project(":core:domain"))
    implementation(libs.aws.dynamodb)
    implementation(libs.aws.ssm)
    implementation(libs.aws.lambda.core)
    implementation(libs.aws.lambda.events)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.register<JavaExec>("seedDevClub") {
    group = "application"
    description = "Seed the dev club book-club into DynamoDB Local (or AWS with DEV_SEED_TARGET=aws)"
    mainClass.set("com.flo.mediaclub.backend.SeedDevClubKt")
    classpath = sourceSets["main"].runtimeClasspath
}

tasks.register<JavaExec>("backfillChapters") {
    group = "application"
    description = "Backfill chapter metadata on shared MEDIA rows in DynamoDB Local (or AWS with DEV_SEED_TARGET=aws)"
    mainClass.set("com.flo.mediaclub.backend.BackfillChaptersKt")
    classpath = sourceSets["main"].runtimeClasspath
}

tasks.register<JavaExec>("backfillGenres") {
    group = "application"
    description = "Backfill and normalize genres on shared MEDIA rows in DynamoDB Local (or AWS with DEV_SEED_TARGET=aws)"
    mainClass.set("com.flo.mediaclub.backend.BackfillGenresKt")
    classpath = sourceSets["main"].runtimeClasspath
}

tasks.register<JavaExec>("backfillClub") {
    group = "application"
    description = "Apply a one-time club backfill JSON plan (BACKFILL_PLAN_PATH; DEV_SEED_TARGET=local|aws)"
    mainClass.set("com.flo.mediaclub.backend.BackfillClubKt")
    classpath = sourceSets["main"].runtimeClasspath
}

/**
 * Stages the unpacked Lambda deployment contents at `build/lambda/`: backend
 * runtime classes at the root and every runtime dependency jar (including
 * `:core:domain`) under `lib/`. CDK's `Code.fromAsset` then zips this directory
 * once for the Lambda deployment package, without adding a third-party Gradle
 * plugin. Do not point the CDK asset at a pre-built zip inside this directory,
 * or the Lambda package becomes a zip-of-zip.
 */
tasks.register<Sync>("buildLambdaArtifact") {
    group = "build"
    description = "Stages Lambda classes and dependency jars at build/lambda/ for the CDK asset"
    into(layout.buildDirectory.dir("lambda"))
    from(sourceSets["main"].output)
    into("lib") {
        from(configurations.runtimeClasspath)
    }
}
