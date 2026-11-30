import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

// Camera answers and on-device OCR shared by the phone and the glasses, so both give the same
// answers under the same hard lines (PRD §8.2). minSdk 29 for Magic Leap 2. ML Kit models are
// bundled: no Google Play services needed.
android {
    namespace = "ai.glimpse.vision"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:perception"))
    api(project(":core:llm"))
    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    api(libs.mlkit.text.recognition)
    api(libs.mlkit.text.recognition.devanagari)
}
