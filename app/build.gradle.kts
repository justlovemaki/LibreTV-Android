import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.chaquo.python")
}

android {
    namespace = "com.fongmi.android.tv.libre"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fongmi.android.tv.libre"
        minSdk = 24
        targetSdk = 35
        versionCode = (findProperty("versionCode") as String?)?.toIntOrNull()
            ?: System.getenv("APP_VERSION_CODE")?.toIntOrNull()
            ?: 7
        versionName = (findProperty("versionName") as String?)?.takeIf { it.isNotBlank() }
            ?: System.getenv("APP_VERSION_NAME")?.takeIf { it.isNotBlank() }
            ?: "1.3.3"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val localProps = Properties().apply {
        val localFile = rootProject.file("local.properties")
        if (localFile.exists()) {
            localFile.inputStream().use { load(it) }
        }
    }
    fun resolveSigningProp(envKey: String, localKey: String): String? =
        System.getenv(envKey)?.takeIf { it.isNotBlank() }
            ?: localProps.getProperty(localKey)?.takeIf { it.isNotBlank() }

    val resolvedKeystorePath = resolveSigningProp("KEYSTORE_PATH", "signing.keystorePath")
    val resolvedKeystoreFile = resolvedKeystorePath?.let { file(it) }?.takeIf { it.exists() }

    signingConfigs {
        create("release") {
            if (resolvedKeystoreFile != null) {
                storeFile = resolvedKeystoreFile
                storePassword = resolveSigningProp("KEYSTORE_PASSWORD", "signing.keystorePassword")
                keyAlias = resolveSigningProp("KEY_ALIAS", "signing.keyAlias")
                keyPassword = resolveSigningProp("KEY_PASSWORD", "signing.keyPassword")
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
            signingConfig = if (resolvedKeystoreFile != null) {
                signingConfigs.getByName("release")
            } else {
                // 未配置正式签名 Keystore 时自动回退调试签名，确保 CI 产出的 Release APK 可直接安装
                signingConfigs.getByName("debug")
            }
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

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            install("requests")
            install("lxml")
            install("pyquery")
            install("beautifulsoup4")
            install("pycryptodome")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    // Compose UI + Material 3 + Icons
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Media3 ExoPlayer (HLS / DASH / RTSP / RTMP / SmoothStreaming / OkHttp + FFmpeg Audio Soft-Decode)
    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3Version")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-datasource-rtmp:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")

    // Networking, JSON, Image Loading, Persistence, QR Code
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.google.zxing:core:3.5.3")

    // QuickJS JavaScript Engine (DRPY / CatVodJS + com.whl.quickjs bridge) & Jsoup HTML Parser
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    implementation("org.jsoup:jsoup:1.18.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
