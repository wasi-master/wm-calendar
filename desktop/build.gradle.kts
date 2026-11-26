import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    alias(libs.plugins.kotlin.compose)
}

// The desktop app: a window, a menu bar and a tray around the shared screens (:shared), over the
// bundled SQLite (:sqlite), packaged by jpackage for macOS, Windows and Linux.

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// A Gradle property, else local.properties, else an environment variable of the same name, else "".
fun buildKey(name: String): String =
    providers.gradleProperty(name).orNull ?: localProperties.getProperty(name) ?: providers.environmentVariable(name).orNull ?: ""

val versionName: String = providers.gradleProperty("wmcalendar.versionName").get()

// jpackage takes only MAJOR[.MINOR[.BUILD]] numbers, so "0.1.0-beta" packages as "0.1.0".
val packageNumbers: String = Regex("""^\d+(\.\d+){0,2}""").find(versionName)?.value ?: "1.0.0"

// macOS refuses a bundle version whose first number is 0, so the Mac package alone carries 0.x.y
// as 1.x.y. Drop this once the app reaches 1.0, or a 0.9 and a 1.9 would share a Mac version.
val macPackageNumbers: String = packageNumbers.split('.').toMutableList()
    .also { if (it[0] == "0") it[0] = "1" }
    .joinToString(".")

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// BuildConfig.kt: the version and the OAuth client ids this build was given. Both ids are
// optional; a build without one does not offer that service. The Google id is a "Desktop app"
// client (loopback redirect), not the phone's iOS-type client.
fun kotlinString(s: String): String =
    "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\$", "\\\$").replace("\n", "\\n") + "\""

val buildConfigDir = layout.buildDirectory.dir("generated/buildconfig/kotlin")
val buildConfigText: String = """
    |package com.wasimaster.wmcalendar.desktop
    |
    |/** Written by the generateBuildConfig task in desktop/build.gradle.kts. */
    |internal object BuildConfig {
    |    const val VERSION: String = ${kotlinString(versionName)}
    |    const val GOOGLE_DESKTOP_CLIENT_ID: String = ${kotlinString(buildKey("wmcalendar.googleDesktopClientId"))}
    |    const val GOOGLE_DESKTOP_CLIENT_SECRET: String = ${kotlinString(buildKey("wmcalendar.googleDesktopClientSecret"))}
    |    const val MS_CLIENT_ID: String = ${kotlinString(buildKey("wmcalendar.msClientId"))}
    |}
    |""".trimMargin()

val generateBuildConfig by tasks.registering {
    description = "Writes BuildConfig.kt with the version and the OAuth client ids."
    val text = buildConfigText
    val outDir = buildConfigDir
    inputs.property("text", text)
    outputs.dir(outDir)
    doLast {
        val pkg = outDir.get().asFile.resolve("com/wasimaster/wmcalendar/desktop")
        pkg.mkdirs()
        pkg.resolve("BuildConfig.kt").writeText(text)
    }
}

kotlin.sourceSets.named("main") {
    kotlin.srcDir(generateBuildConfig)
}

// The window and tray icons, read from the repository's icon set rather than copied in.
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("assets/icon")) {
        include("wm-calendar-32.png", "wm-calendar-256.png")
        into("icon")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sqlite"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    // Ktor's HttpClient() finds its engine on the classpath; the shared code names none.
    implementation(libs.ktor.client.okhttp)
    // DPAPI on Windows, for the secrets file. Loaded only on Windows.
    implementation("net.java.dev.jna:jna-platform:5.17.0")
}

// .icns and .ico are made from the PNGs by desktop/tools/make_icons.py; until it has been run,
// the Mac and Windows packages carry jpackage's default icon.
val macIcon = file("icons/wm-calendar.icns")
val windowsIcon = file("icons/wm-calendar.ico")
val linuxIcon = rootProject.file("assets/icon/wm-calendar-512.png")

compose.desktop {
    application {
        mainClass = "com.wasimaster.wmcalendar.desktop.MainKt"

        // Nothing is shrunk or renamed: Ktor, kotlinx.serialization and JNA find classes by name.
        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "WM Calendar"
            packageVersion = packageNumbers
            description = "A calendar that keeps your events on your computer and syncs with CalDAV, Google and Outlook."
            vendor = "Wasi Master"
            copyright = "Copyright (c) 2026 Wasi Master. MIT License."
            licenseFile.set(rootProject.file("LICENSE"))
            // The whole runtime: TLS on JDK 17 to 21 needs jdk.crypto.ec, which later JDKs fold into
            // java.base, and JNA wants jdk.unsupported. `./gradlew :desktop:suggestRuntimeModules`
            // gives the short list if the package ever needs to shrink.
            includeAllModules = true

            // .ics files open in the app on all three systems (CFBundleDocumentTypes on macOS, a
            // MIME type and .desktop entry on Linux, a file association on Windows).
            fileAssociation(mimeType = "text/calendar", extension = "ics", description = "Calendar file")

            macOS {
                bundleID = "com.wasimaster.wmcalendar"
                packageVersion = macPackageNumbers
                dmgPackageVersion = macPackageNumbers
                pkgPackageVersion = macPackageNumbers
                appCategory = "public.app-category.productivity"
                if (macIcon.exists()) iconFile.set(macIcon)
                infoPlist {
                    // webcal: and webcals: links open the subscribe screen.
                    extraKeysRawXml = """
                        <key>CFBundleURLTypes</key>
                        <array>
                          <dict>
                            <key>CFBundleURLName</key>
                            <string>com.wasimaster.wmcalendar.webcal</string>
                            <key>CFBundleURLSchemes</key>
                            <array>
                              <string>webcal</string>
                              <string>webcals</string>
                            </array>
                          </dict>
                        </array>
                    """.trimIndent()
                }
            }

            windows {
                menuGroup = "WM Calendar"
                shortcut = true
                perUserInstall = true
                dirChooser = true
                // Fixed for the life of the app, so a new MSI replaces the old install.
                upgradeUuid = "6d7c2bb3-74fa-4cff-8e16-cd06fd20ff73"
                if (windowsIcon.exists()) iconFile.set(windowsIcon)
            }

            linux {
                // Debian and RPM package names may not hold spaces.
                packageName = "wm-calendar"
                // The Debian section and RPM group; the menu group becomes the .desktop entry's category.
                appCategory = "utils"
                menuGroup = "Office"
                shortcut = true
                rpmLicenseType = "MIT"
                iconFile.set(linuxIcon)
            }
        }
    }
}
