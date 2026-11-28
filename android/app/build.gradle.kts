plugins {
    id("com.android.application")
}

android {
    namespace = "dev.akkord.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.akkord.mobile"
        minSdk = 24
        targetSdk = 35
        versionCode = 53
        versionName = "5.2"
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
}

