plugins {
    kotlin("multiplatform")
}

// Bringing calendars in from elsewhere and keeping them current. Plain Kotlin over a small
// [com.wasimaster.wmcalendar.sync.PlainHttp], so every source runs in a JVM test against a fake
// network. OkHttp on the phone (which already carries it), Ktor everywhere else.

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
            api(project(":data"))
            // Optional AI reading of quick add: the suite's dependency-free chat layer, any provider.
            api("com.wasimaster.wmsuite:ai")
            api(libs.ktor.client.core)
        }
        jvmMain.dependencies {
            implementation(libs.okhttp)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(kotlin("test-junit"))
            implementation(libs.kotlinx.coroutines.test)
            // The Ktor classes run against a stand-in engine.
            implementation(libs.ktor.client.mock)
            implementation("org.xerial:sqlite-jdbc:3.54.1.0")
        }
    }
}
