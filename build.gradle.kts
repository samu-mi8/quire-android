plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

// Keep build output outside OneDrive: thousands of generated files would only slow down sync.
val localBuild = System.getenv("LOCALAPPDATA")?.let { file("$it/quire-android-build") }
if (localBuild != null) {
    allprojects {
        layout.buildDirectory.set(localBuild.resolve(project.name))
    }
}
