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
    // Strict for the phone alone. The browser target's Kotlin/JS plugin adds its own download
    // repositories for Node.js, Yarn and Binaryen to the project, which strict mode refuses.
    val wasm = "wasm" in (providers.gradleProperty("wm.kmp.targets").orNull ?: "jvm,wasm,native").split(',').map { it.trim() }
    repositoriesMode.set(if (wasm) RepositoriesMode.PREFER_PROJECT else RepositoriesMode.FAIL_ON_PROJECT_REPOS)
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

// Off the phone, on the same core. Compose Multiplatform for the desktop and the browser, with
// their screens in :shared; :sqlite is the bundled SQLite the desktop and the terminal use;
// :native is the core as a C library, which the terminal app in tui/ (Rust) links.
// `-Pwm.kmp.targets=jvm` (the F-Droid recipe) leaves them all out.
val wmTargets = (providers.gradleProperty("wm.kmp.targets").orNull ?: "jvm,wasm,native").split(',').map { it.trim() }.toSet()
if (wmTargets.size > 1 || "jvm" !in wmTargets) {
    include(":sqlite")
    include(":shared")
    include(":desktop")
    if ("wasm" in wmTargets) include(":web")
    if ("native" in wmTargets) include(":native")
}
