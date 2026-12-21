plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "edu.oakridge.campus"
    compileSdk = 35

    defaultConfig {
        applicationId = "edu.oakridge.campus"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0"

        // Primary production EduNex API (edunexpro.vercel.app) + current dev/shared/emulator presets
        buildConfigField("String", "API_BASE_URL", "\"https://edunexpro.vercel.app\"")
        buildConfigField("String", "DEV_API_BASE_URL", "\"https://ais-dev-n45srjvvpcwtaurgrzwjvk-241299492085.asia-east1.run.app\"")
        buildConfigField("String", "SHARED_API_BASE_URL", "\"https://ais-pre-n45srjvvpcwtaurgrzwjvk-241299492085.asia-east1.run.app\"")
        buildConfigField("String", "LOCAL_API_BASE_URL", "\"http://10.0.2.2:3000\"")
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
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

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
}
