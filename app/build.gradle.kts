import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.junit5)
}

android {
    namespace = "ai.glimpse"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.glimpse"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Public demo builds: -Pglimpse.demoServer=https://<demo domain>. Empty means no demo gateway.
        // A URL, never a credential: the gateway holds no key the phone could extract.
        val demoServer = providers.gradleProperty("glimpse.demoServer").orElse("").get()
        require(demoServer.isEmpty() || demoServer.startsWith("https://")) { "glimpse.demoServer must be an https URL" }
        buildConfigField("String", "DEMO_SERVER_URL", "\"$demoServer\"")
    }

    // Release signing comes only from Gradle properties kept outside the repo
    // (~/.gradle/gradle.properties or -P flags). Without them, release builds are unsigned.
    val signingStore = providers.gradleProperty("glimpse.signing.storeFile").orNull
    if (signingStore != null) {
        signingConfigs.create("release") {
            storeFile = file(signingStore)
            storePassword = providers.gradleProperty("glimpse.signing.storePassword").get()
            keyAlias = providers.gradleProperty("glimpse.signing.keyAlias").get()
            keyPassword = providers.gradleProperty("glimpse.signing.keyPassword").get()
        }
    }
    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Robolectric screenshot tests need resources (fonts) and a real Application.
            isIncludeAndroidResources = true
            all {
                it.systemProperties["robolectric.pixelCopyRenderMode"] = "hardware"
                // Screenshot tests always write images; they compare nothing.
                it.systemProperties["roborazzi.test.record"] = "true"
                it.maxHeapSize = "2g"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":android:a11y"))
    implementation(project(":android:vision"))
    implementation(project(":core:policy"))
    implementation(project(":core:audit"))
    implementation(project(":core:intent"))
    implementation(project(":core:llm"))
    implementation(project(":core:voice"))
    implementation(project(":core:screensight"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testImplementation(libs.junit5.params)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)

    // JVM screenshot rendering (Robolectric native graphics + Roborazzi). JUnit 4 tests run
    // on the JUnit Platform through the vintage engine, next to the JUnit 5 tests.
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
