plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "jp.example.mimamori"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.example.mimamori"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-phase0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Phase 0 は依存を最小化するため、Jetpack Compose や AndroidX は使わず
// Android 標準の Activity / View だけで作っています。
dependencies {
}
