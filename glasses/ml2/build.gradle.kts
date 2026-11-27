import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

// Glimpse for AI glasses. Test device: Magic Leap 2 (AOSP Android 10 / API 29, no Google
// Play services; see docs/glasses/ML2-PLATFORM-NOTES.md). Installs on any Android 10+ device,
// so a spare phone can stand in for glasses during development.
android {
    namespace = "ai.glimpse.glasses"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.glimpse.glasses"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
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
    // Connected to the phone: the glasses are its eyes, ears, mouth and buttons.
    implementation(project(":core:devices"))
    // On their own (phone out of range, with the user's consent): the same assistant and
    // perception code as the phone, minus errands and payments, which are handed back later.
    implementation(project(":core:standalone"))
    implementation(project(":core:assistant"))
    implementation(project(":android:vision"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
