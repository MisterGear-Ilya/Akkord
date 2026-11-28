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
        versionCode = 61
        versionName = "6.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    implementation("org.jsoup:jsoup:1.18.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
}

