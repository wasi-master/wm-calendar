plugins {
    kotlin("multiplatform")
    id("org.jetbrains.compose")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The app off the phone: every screen, the theme and the grids, in Compose Multiplatform, for
// the desktop (:desktop) and the browser (:web). The platform reaches it only through [Host].
val wmTargets = (providers.gradleProperty("wm.kmp.targets").orNull ?: "jvm,wasm,native").split(',').map { it.trim() }.toSet()

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    if ("wasm" in wmTargets) {
        @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
        wasmJs { browser() }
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
        commonMain {
            // The suite's Material Symbols, drawn as ImageVectors with no Android import: the same
            // sources the phone compiles, built here for Compose Multiplatform.
            kotlin.srcDir("../vendor/wm-suite/icons/src/main/java")
            dependencies {
                api(project(":sync"))
                api("com.wasimaster.wmsuite:when")
                api(compose.runtime)
                api(compose.foundation)
                api(compose.animation)
                api(compose.material3)
                api(compose.ui)
                // Only the Icons receiver object the suite's icons hang off.
                implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
                implementation(libs.kotlinx.serialization.json)
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.common)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(libs.junit)
                implementation(kotlin("test-junit"))
                implementation(libs.kotlinx.coroutines.test)
                implementation("org.xerial:sqlite-jdbc:3.54.1.0")
            }
        }
    }
}
