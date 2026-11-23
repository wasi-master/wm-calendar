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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "wm-calendar"

// The WM Suite libraries come from source, so F-Droid and CI need nothing but this
// checkout. `com.wasimaster.wmsuite:<module>` resolves to vendor/wm-suite.
includeBuild("vendor/wm-suite")

// Plain Kotlin, no Android: the calendar's logic and its store.
include(":engine")
include(":data")
include(":sync")

// Android libraries.
include(":platform")
include(":prefs")
include(":reminders")
include(":ui:kit")
include(":ui:grids")

include(":app")
