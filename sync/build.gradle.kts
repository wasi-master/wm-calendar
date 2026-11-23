plugins {
    kotlin("jvm")
}

// Bringing calendars in from elsewhere and keeping them current. Plain Kotlin, so every
// source runs in a JVM test against a fake network.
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
    api(project(":data"))
    implementation(libs.okhttp)
    // Optional AI reading of quick add: the suite's dependency-free chat layer, any provider.
    api("com.wasimaster.wmsuite:ai")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.xerial:sqlite-jdbc:3.54.1.0")
}
