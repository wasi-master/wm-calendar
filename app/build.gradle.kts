import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Three builds from one tree, chosen by Gradle properties rather than flavours:
//   standard   every sync service
//   F-Droid    -Pwmcalendar.fdroid=true, no Google artifact (there is none to drop yet: Google
//              Calendar is reached over plain REST in every build)
//   offline    -Pwmcalendar.offline=true, no INTERNET permission: local, phone, contacts and
//              folder calendars only
// src/google holds code for the standard build; src/nogoogle has the same names doing without.
val offline = providers.gradleProperty("wmcalendar.offline").orNull == "true"
val fdroid = providers.gradleProperty("wmcalendar.fdroid").orNull == "true"
val googleExtras = !offline && !fdroid

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

fun appKey(name: String, env: String = name): String =
    providers.gradleProperty(name).orNull ?: localProperties.getProperty(name) ?: providers.environmentVariable(env).orNull ?: ""

// The family's release key, read the same way the keyboard reads it and never kept in the repo.
// The sibling bridges trust an app by its signing certificate. Without the key the release
// build is unsigned.
val releaseStoreFile = appKey("RELEASE_STORE_FILE")

android {
    // Known findings, all of one kind (resource and locale reads in composables, which the
    // activity's recreation on a configuration change keeps fresh), are kept in the baseline so
    // lint fails only on new problems.
    lint {
        baseline = file("lint-baseline.xml")
    }
    namespace = "com.wasimaster.wmcalendar"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        applicationId = "com.wasimaster.wmcalendar"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("wmcalendar.versionCode").get().toInt()
        versionName = providers.gradleProperty("wmcalendar.versionName").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "GOOGLE_EXTRAS", googleExtras.toString())
        buildConfigField("boolean", "FDROID", fdroid.toString())
        buildConfigField("boolean", "OFFLINE", offline.toString())
        // A build without a client id does not offer that service.
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"${appKey("wmcalendar.googleClientId")}\"")
        buildConfigField("String", "MS_CLIENT_ID", "\"${appKey("wmcalendar.msClientId")}\"")
        // Google sends the sign-in back on the reversed client id; without one, a scheme nothing uses.
        manifestPlaceholders["googleScheme"] = appKey("wmcalendar.googleClientId").removeSuffix(".apps.googleusercontent.com")
            .let { if (it.isEmpty()) "com.wasimaster.wmcalendar.nogoogle" else "com.googleusercontent.apps.$it" }
    }
    // Only the languages the app's own strings (WM Suite's settings screens) are translated
    // into. Without this every library's translations ship too (about 100 configurations,
    // most in languages nothing of ours speaks), stored uncompressed in resources.arsc.
    androidResources {
        localeFilters += listOf(
            "en", "ar", "bg", "bn", "ca", "cs", "da", "de", "el", "es", "et", "fa", "fi", "fr", "gu",
            "hi", "hr", "hu", "in", "is", "it", "iw", "ja", "kn", "ko", "lt", "lv", "ml", "mr", "nl",
            "no", "pa", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "sw", "ta", "te", "th", "tr", "uk",
            "ur", "vi", "zh-rCN", "zu",
        )
        // OkHttp's Android artifact ships its public-suffix list as an asset, and it stays:
        // CalDAV's redirect check (OkDavHttp.sameSite) asks for a top private domain, which
        // throws without the list, and the password would then never follow iCloud's redirect
        // to its pNN-caldav.icloud.com host.
    }
    // The dependency block is an encrypted list of libraries only Google Play can read;
    // F-Droid rejects it, and it costs a few KB in every APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    signingConfigs {
        create("release") {
            if (releaseStoreFile.isNotEmpty() && file(releaseStoreFile).exists()) {
                storeFile = file(releaseStoreFile)
                storePassword = appKey("RELEASE_STORE_PASSWORD")
                keyAlias = appKey("RELEASE_KEY_ALIAS")
                keyPassword = appKey("RELEASE_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            // One line, with findByName: F-Droid's builder deletes signing lines.
            signingConfig = signingConfigs.findByName("release")?.takeIf { it.storeFile?.exists() == true }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release minus R8: release-signed, so the installed siblings trust it, and quick to
        // build. What it does not test is anything R8 does; that is release's job.
        create("fast") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            optimization { enable = false }
            matchingFallbacks += listOf("release")
        }
    }
    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            // Library licence copies, version stamps and Kotlin metadata only reflection reads
            // (there is no kotlin-reflect here). META-INF/services stays: ServiceLoader needs it.
            "META-INF/androidx/**", "META-INF/*.version", "META-INF/*.kotlin_module", "META-INF/**/*.kotlin_module",
            "kotlin/**", "DebugProbesKt.bin",
            // BouncyCastle's message bundles for a certificate-path reviewer R8 removes anyway.
            "org/bouncycastle/**",
            "okhttp3/internal/publicsuffix/**",
        )
    }
    // The offline build drops the permission, so no line of code can reach a network.
    if (offline) {
        listOf("debug", "release", "fast").forEach { sourceSets[it].manifest.srcFile("src/offline/AndroidManifest.xml") }
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    testOptions.unitTests.all {
        it.systemProperty("roborazzi.test.record", "true")
        it.maxHeapSize = "3g"
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addStaticSourceDirectory(if (googleExtras) "src/google/java" else "src/nogoogle/java")
    }
}

// Nothing here or in WM Suite uses AppCompat (the theme is the platform's Material one), but
// settings-ui still declares it. Dropping it takes its fragment, drawables and strings with it.
configurations.configureEach {
    if (!name.contains("Test", ignoreCase = true)) exclude(group = "androidx.appcompat")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // The core's times are kotlin.time's Instant and Duration, as the shared modules use them.
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(project(":data"))
    implementation(project(":platform"))
    implementation(project(":reminders"))
    implementation(project(":sync"))
    implementation(project(":prefs"))
    implementation(project(":ui:kit"))
    implementation(project(":ui:grids"))

    implementation("com.wasimaster.wmsuite:theme")
    implementation("com.wasimaster.wmsuite:ui-core")
    implementation("com.wasimaster.wmsuite:settings-ui")
    implementation("com.wasimaster.wmsuite:when")
    implementation("com.wasimaster.wmsuite:icons")
    implementation("com.wasimaster.wmsuite:calendar-core")
    implementation("com.wasimaster.wmsuite:sinks")

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.adaptive)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
