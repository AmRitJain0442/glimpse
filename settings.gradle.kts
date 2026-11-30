pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Glimpse"

include(":core:common")
include(":core:policy")
include(":core:audit")
include(":core:intent")
include(":core:llm")
include(":core:voice")
include(":core:screensight")
include(":core:designsystem")
include(":core:money")
include(":core:perception")
include(":core:agent")
include(":core:compose")
include(":core:assist")
include(":core:metering")
include(":core:assistant")
include(":core:devices")
include(":core:standalone")
// The browser demo server (pure JVM): what `docker compose up` runs.
include(":server")

// Android modules need the Android SDK. The Docker build sets GLIMPSE_JVM_ONLY=1 and builds
// only the JVM core plus the server.
if (System.getenv("GLIMPSE_JVM_ONLY") != "1") {
    include(":app")
    include(":glasses:ml2")
    include(":android:a11y")
    include(":android:vision")
}
