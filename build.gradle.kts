plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
}

// One task for every JVM and Android unit test, so a run never skips :app.
tasks.register("unitTests") {
    group = "verification"
    description = "Runs the unit tests of every module."
    dependsOn(
        ":engine:jvmTest", ":data:jvmTest", ":sync:jvmTest",
        ":platform:testDebugUnitTest", ":prefs:testDebugUnitTest", ":reminders:testDebugUnitTest", ":ui:kit:testDebugUnitTest", ":ui:grids:testDebugUnitTest",
        ":app:testDebugUnitTest",
    )
}

// The desktop shell's tests, when the off-phone modules are part of the build.
gradle.projectsEvaluated {
    findProject(":shared")?.let { tasks.named("unitTests") { dependsOn(":shared:desktopTest") } }
}
