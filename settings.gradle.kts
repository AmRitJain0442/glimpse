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

include(":app")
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
include(":glasses:ml2")
include(":android:a11y")
include(":android:vision")
