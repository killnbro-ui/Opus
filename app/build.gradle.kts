plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.opus.music"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.opus.music"
        minSdk = 23
        targetSdk = 35
        versionCode = 12
        versionName = "1.0.10"
        multiDexEnabled = true
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("OPUS_KEYSTORE_PATH")
            enableV1Signing = true
            enableV2Signing = true
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("OPUS_KEYSTORE_PASS") ?: "opus1234"
                keyAlias = System.getenv("OPUS_KEY_ALIAS") ?: "opus"
                keyPassword = System.getenv("OPUS_KEY_PASS") ?: "opus1234"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (!System.getenv("OPUS_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        dex {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.multidex:multidex:2.0.1")

    // Jetpack Compose UI (lightweight, works from Android 5.0 API 21 -> Android 15 API 35)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Media3 ExoPlayer + Background MediaSessionService + SimpleCache Disk Streaming Cache
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")

    // Networking & Async
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Fast lightweight image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Real-time frosted / rough-glass backdrop blur (API 21+ safe, GPU blur + noise grain on Android 12+)
    implementation("dev.chrisbanes.haze:haze:1.1.1")

    // Exact SimpMusic Liquid Glass engine (Kyant Backdrop: AGSL refraction lens on Android 13+)
    implementation("io.github.kyant0:backdrop:1.0.6")
}
