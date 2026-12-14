import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signing key path and password live in local.properties, outside git.
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.quire.wear"
    compileSdk = 37

    defaultConfig {
        // Same applicationId and signing key as the phone app: required by the Data Layer.
        applicationId = "app.quire"
        // Wear OS 3+ (Pixel Watch ships with it)
        minSdk = 30
        targetSdk = 36
        // Watch builds use their own versionCode range so they never collide with the phone's.
        versionCode = 1000001
        versionName = "0.1.0"
    }

    signingConfigs {
        create("quire") {
            storeFile = file(local.getProperty("quire.keystore", "missing.keystore"))
            storePassword = local.getProperty("quire.keystorePassword", "")
            keyAlias = "quire"
            keyPassword = local.getProperty("quire.keystorePassword", "")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("quire")
        }
        release {
            signingConfig = signingConfigs.getByName("quire")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.input)
    debugImplementation(libs.compose.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.coil.compose)
}
