plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

// The store, over a plain [com.wasimaster.wmcalendar.data.Sql] so the same code runs on the
// phone's SQLite and, in tests, on SQLite through JDBC.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":engine"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    // SQLite in a JVM test. Apache-2.0; never shipped.
    testImplementation("org.xerial:sqlite-jdbc:3.54.1.0")
}
