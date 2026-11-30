import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("ai.glimpse.server.MainKt")
    applicationName = "glimpse-server"
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// The browser demo: the same assistant engine as the phone (:core:assistant), served over
// HTTP with the JDK's built-in server, so the Docker image needs no web framework.
dependencies {
    implementation(project(":core:assistant"))
    implementation(project(":core:intent"))
    implementation(project(":core:llm"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
}
