plugins {
    kotlin("multiplatform")
}

// [com.wasimaster.wmcalendar.data.Sql] over androidx.sqlite's bundled SQLite, for the desktop app
// (JVM) and the core the terminal app links (macOS and Linux). The browser has sql.js instead.

// Which targets to build: every one by default; `-Pwm.kmp.targets=jvm` for the phone alone
// (the F-Droid recipe), so no Kotlin/Native toolchain is fetched for it.
val wmTargets = (providers.gradleProperty("wm.kmp.targets").orNull ?: "jvm,wasm,native").split(',').map { it.trim() }.toSet()

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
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
            "kotlinx.cinterop.ExperimentalForeignApi",
        )
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":data"))
            implementation(libs.androidx.sqlite)
            implementation(libs.androidx.sqlite.bundled)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(kotlin("test-junit"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
