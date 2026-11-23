plugins {
    // Version-less: the Kotlin plugin is on the build classpath through the Compose plugin.
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

// Plain Kotlin with no Android import: the calendar's rules, so they run in a JVM test as they
// run on the phone.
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
    api("com.wasimaster.wmsuite:calendar-core")
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
