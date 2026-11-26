plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlin.serialization)
}

// Plain Kotlin with no platform import: the calendar's rules, so they run in a JVM test as they
// run on the phone, the desktop, in a browser and in the terminal app.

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
            api("com.wasimaster.wmsuite:calendar-core")
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(kotlin("test-junit"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
