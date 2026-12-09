import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.noragami.aidtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.noragami.aidtv"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        // Доступ приложения к API kino.pub (OAuth device flow). Не в коде: из секретов
        // GitHub (KINOPUB_CLIENT_ID / KINOPUB_CLIENT_SECRET) или из local.properties.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        fun conf(k: String) = (System.getenv(k) ?: local.getProperty(k) ?: "").replace("\"", "")
        buildConfigField("String", "KINOPUB_CLIENT_ID", "\"${conf("KINOPUB_CLIENT_ID")}\"")
        buildConfigField("String", "KINOPUB_CLIENT_SECRET", "\"${conf("KINOPUB_CLIENT_SECRET")}\"")
        // YouTube: OAuth-клиент Google типа «TV and Limited Input devices» (YOUTUBE_CLIENT_ID / YOUTUBE_CLIENT_SECRET).
        buildConfigField("String", "YOUTUBE_CLIENT_ID", "\"${conf("YOUTUBE_CLIENT_ID")}\"")
        buildConfigField("String", "YOUTUBE_CLIENT_SECRET", "\"${conf("YOUTUBE_CLIENT_SECRET")}\"")
    }

    // Постоянный ключ подписи — локально (aidtv.keystore, в .gitignore) или из
    // секретов GitHub. С ним новые сборки ставятся поверх старых.
    val keystore = file("aidtv.keystore")
    val keyPass = System.getenv("AIDTV_KEYSTORE_PASSWORD")
        ?: file("aidtv.keystore.password").takeIf { it.exists() }?.readText()?.trim()
    val haveKey = keystore.exists() && !keyPass.isNullOrEmpty()
    signingConfigs {
        if (haveKey) create("aidtv") {
            storeFile = keystore
            storePassword = keyPass
            keyAlias = "aidtv"
            keyPassword = keyPass
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("aidtv") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
}
