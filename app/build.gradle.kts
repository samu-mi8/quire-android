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
    namespace = "app.quire"
    compileSdk = 37

    defaultConfig {
        // Phone and watch apps MUST share applicationId and signing key,
        // otherwise the Wearable Data Layer refuses to sync between them.
        applicationId = "app.quire"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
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
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    debugImplementation(libs.compose.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.work)
}
