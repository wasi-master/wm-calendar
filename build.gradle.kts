plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// One task for every JVM and Android unit test, so a run never skips :app.
tasks.register("unitTests") {
    group = "verification"
    description = "Runs the unit tests of every module."
    dependsOn(
        ":engine:test", ":data:test", ":sync:test",
        ":platform:testDebugUnitTest", ":prefs:testDebugUnitTest", ":reminders:testDebugUnitTest", ":ui:kit:testDebugUnitTest", ":ui:grids:testDebugUnitTest",
        ":app:testDebugUnitTest",
    )
}
