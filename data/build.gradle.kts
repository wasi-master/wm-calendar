plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlin.serialization)
}

// The store, over a plain [com.wasimaster.wmcalendar.data.Sql] so the same code runs on the
// phone's SQLite, the desktop's and the terminal's bundled SQLite, sql.js in a browser and, in
// tests, SQLite through JDBC.

// Which targets to build: every one by default; `-Pwm.kmp.targets=jvm` for the phone alone
// (the F-Droid recipe), so no Node, npm or Kotlin/Native toolchain is fetched for it.
val wmTargets = (providers.gradleProperty("wm.kmp.targets").orNull ?: "jvm,wasm,native").split(',').map { it.trim() }.toSet()

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    if ("wasm" in wmTargets) {
        @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
        wasmJs { browser() }
    }
    if ("native" in wmTargets) {
        macosArm64()
        macosX64()
        linuxX64()
        linuxArm64()
    }
    compilerOptions {
        optIn.addAll(
            "kotlin.time.ExperimentalTime",
            "kotlin.uuid.ExperimentalUuidApi",
            "kotlin.io.encoding.ExperimentalEncodingApi",
            "kotlin.js.ExperimentalWasmJsInterop",
            "kotlinx.cinterop.ExperimentalForeignApi",
        )
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":engine"))
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(kotlin("test-junit"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            // SQLite in a JVM test. Apache-2.0; never shipped.
            implementation("org.xerial:sqlite-jdbc:3.54.1.0")
        }
    }
}
