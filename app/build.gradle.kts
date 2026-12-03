plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.kimocheese.posprinter"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.kimocheese.posprinter"
        minSdk = 25          // Máy POS iPOS iAP200 chạy Android 7.1.2
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    // Dùng 1 keystore cố định để bản mới cài đè được bản cũ (không phải gỡ app).
    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("keystore/kimocheese.keystore")
            storePassword = "kimocheese"
            keyAlias = "kimocheese"
            keyPassword = "kimocheese"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
