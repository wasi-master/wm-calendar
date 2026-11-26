plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlin.serialization)
}

// The calendar's core as a static C library for the terminal app in tui/ (Rust). Four calls
// cross the boundary (wmcal_open, wmcal_call, wmcal_free, wmcal_close) and everything else is
// JSON, described in API.md. settings.gradle.kts includes this module only when native targets
// are built, so there is no target gating here.
//
// ./gradlew :native:linkReleaseStaticMacosArm64 writes
// native/build/bin/macosArm64/releaseStatic/libwmcalcore.a (and libwmcalcore_api.h), which
// tui/build.rs links.

kotlin {
    listOf(macosArm64(), macosX64(), linuxX64(), linuxArm64()).forEach { target ->
        target.binaries {
            staticLib {
                baseName = "wmcalcore"
            }
        }
    }
    compilerOptions {
        optIn.addAll(
            "kotlin.time.ExperimentalTime",
            "kotlin.uuid.ExperimentalUuidApi",
            "kotlin.io.encoding.ExperimentalEncodingApi",
            "kotlin.js.ExperimentalWasmJsInterop",
            "kotlinx.cinterop.ExperimentalForeignApi",
            "kotlin.experimental.ExperimentalNativeApi",
        )
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        nativeMain.dependencies {
            implementation(project(":sync"))
            implementation(project(":sqlite"))
            implementation("com.wasimaster.wmsuite:when")
            implementation(libs.kotlinx.serialization.json)
        }
        // Ktor's engines: NSURLSession on macOS, libcurl on Linux (linked by tui/build.rs).
        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        linuxMain.dependencies {
            implementation(libs.ktor.client.curl)
        }
    }
}
