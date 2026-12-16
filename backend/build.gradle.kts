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

/**
 * Packages the backend runtime classes and every runtime dependency jar into
 * the zip consumed by the CDK Lambda asset, without adding a third-party
 * Gradle plugin. Lambda's Java runtime loads classes from the root and jars
 * from `lib/`.
 */
tasks.register<Zip>("buildLambdaArtifact") {
    group = "build"
    description = "Builds the Lambda deployment zip at build/lambda/mediaclub-backend.zip"
    archiveFileName.set("mediaclub-backend.zip")
    destinationDirectory.set(layout.buildDirectory.dir("lambda"))
    isReproducibleFileOrder = true
    isPreserveFileTimestamps = false
    from(sourceSets["main"].output)
    into("lib") {
        from(configurations.runtimeClasspath)
    }
}
