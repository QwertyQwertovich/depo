plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.perron"
    compileSdk = 35
    defaultConfig {
        applicationId = "de.perron"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "0.2"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // installed by hand, not through Play: the "all packages" permission is what a launcher needs
    lint { disable += "QueryAllPackagesPermission" }
}
