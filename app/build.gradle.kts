plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ylq.bluewhalepet"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ylq.bluewhalepet"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "5.0"
    }

    // Persistent signing key kept outside the repo (~/workspace/.tools/signing)
    // so every version installs over the previous one. Falls back to the
    // default debug key when the file is absent (e.g. a fresh clone).
    val petKeystore = file("../../.tools/signing/pet.keystore")
    signingConfigs {
        if (petKeystore.exists()) {
            getByName("debug") {
                storeFile = petKeystore
                storePassword = "bluewhalepet"
                keyAlias = "pet"
                keyPassword = "bluewhalepet"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
