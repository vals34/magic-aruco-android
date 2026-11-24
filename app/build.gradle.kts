plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.vals34.magic"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vals34.magic"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-skeleton"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        viewBinding = true
    }

    // OpenCV et FFmpegKit embarquent chacun un libc++_shared.so.
    packaging {
        jniLibs {
            pickFirsts += "lib/**/libc++_shared.so"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.constraintlayout)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    // Encodage / composition alternative à FFmpegKit (préférable à long terme).
    implementation(libs.androidx.media3.transformer)

    implementation(libs.opencv)

    // Fork maintenu de FFmpegKit (même package com.arthenica.ffmpegkit que l'upstream retiré).
    // Si la dépendance pose problème (taille APK, licence, 16 Ko pages), basculer
    // uniquement sur Media3 Transformer / MediaCodec — voir ARCHITECTURE.md.
    implementation(libs.ffmpegkit.full)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
}
