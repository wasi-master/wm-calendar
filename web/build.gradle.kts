plugins {
    kotlin("multiplatform")
    id("org.jetbrains.compose")
    alias(libs.plugins.kotlin.compose)
}

// The web app: the shared screens (:shared) in a browser tab, on Kotlin/Wasm. This module is the
// shell around them: storage in sql.js, notifications through a service worker, sign-in by popup,
// files, and the page itself (src/wasmJsMain/resources). settings.gradle.kts includes it only when
// the wasm target is built. The self-hosted CORS proxy for calendar servers is in proxy/, outside
// the Gradle build.

// The app's version, as the phone's: gradle.properties' wmcalendar.versionName, written into a
// small Kotlin file so About shows it.
val appVersionName = providers.gradleProperty("wmcalendar.versionName")
val generatedVersionDir = layout.buildDirectory.dir("generated/wmcalendar-version")
val generateAppVersion by tasks.registering {
    // Locals, so the action captures no script object (configuration cache).
    val version = appVersionName
    val outDir = generatedVersionDir
    inputs.property("version", version)
    outputs.dir(outDir)
    doLast {
        val file = outDir.get().file("com/wasimaster/wmcalendar/web/AppVersion.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package com.wasimaster.wmcalendar.web\n\n" +
                "/** The app's version, from gradle.properties. Written by the build. */\n" +
                "internal const val APP_VERSION = \"${version.get()}\"\n",
        )
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig {
                outputFileName = "wmcalendar.js"
            }
        }
        binaries.executable()
    }
    compilerOptions {
        optIn.addAll(
            "kotlin.time.ExperimentalTime",
            "kotlin.uuid.ExperimentalUuidApi",
            "kotlin.io.encoding.ExperimentalEncodingApi",
            "kotlin.js.ExperimentalWasmJsInterop",
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "androidx.compose.animation.ExperimentalSharedTransitionApi",
        )
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        val wasmJsMain by getting {
            kotlin.srcDir(generateAppVersion)
            dependencies {
                implementation(project(":shared"))
                implementation(compose.ui)
                // window, document and the DOM types: out of the Wasm standard library since Kotlin 2.2.
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.5.0")
                // Ktor's engine for the browser: fetch. The shared code's HttpClient() finds it.
                implementation(libs.ktor.client.js)
                // SQLite compiled to WebAssembly. Not bundled: webpack.config.d/sqljs.js copies its
                // script and its .wasm next to index.html, which loads them as plain files.
                implementation(npm("sql.js", "1.17.0"))
                // The IANA time zone database for kotlinx-datetime in a browser (Main.kt imports it).
                implementation(npm("@js-joda/timezone", libs.versions.jsJodaTimezone.get()))
            }
        }
    }
}
