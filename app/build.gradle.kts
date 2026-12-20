plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dts.androidbox"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dts.androidbox"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("PROJECT_BUILD_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "2.0.${System.getenv("PROJECT_BUILD_NUMBER")?.toIntOrNull() ?: 1}"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // Sử dụng keystore cố định (dts-debug.keystore) để mọi bản build trên Codemagic
    // luôn có cùng chữ ký, tránh lỗi "Conflicting app signatures (-7)" khi cập nhật đè.
    signingConfigs {
        getByName("debug") {
            val envKeystorePath = System.getenv("DTS_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
            storeFile = if (envKeystorePath != null) file(envKeystorePath) else file("dts-debug.keystore")
            storePassword = System.getenv("DTS_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() } ?: "android"
            keyAlias = System.getenv("DTS_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "androiddebugkey"
            keyPassword = System.getenv("DTS_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: "android"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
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
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.code.gson:gson:2.11.0")

    // Native interactive OpenStreetMap (no WebView / CDN / API key required)
    implementation("org.osmdroid:osmdroid-android:6.1.18")

    // Live CameraX + ML Kit (QR/Barcode & OCR MAC auto-scanner)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.mlkit:barcode-scanning:17.2.0")
    implementation("com.google.mlkit:text-recognition:16.0.0")

    // Google Sign-In (native account chooser)
    implementation("com.google.android.gms:play-services-auth:21.2.0")
}
