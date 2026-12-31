plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.akprojector.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.akprojector.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "2.1.2"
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
