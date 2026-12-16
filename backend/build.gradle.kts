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
    description = "Seed the dev club book-club into DynamoDB Local"
    mainClass.set("com.flo.mediaclub.backend.SeedDevClubKt")
    classpath = sourceSets["main"].runtimeClasspath
}
