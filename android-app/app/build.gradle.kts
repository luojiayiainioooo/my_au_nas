plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.auconputer.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.auconputer.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 24
        versionName = "2.1.0"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("hub") {
            dimension = "edition"
            applicationId = "io.github.auconputer.hub"
            buildConfigField("boolean", "IS_HUB_EDITION", "true")
            manifestPlaceholders["appLabel"] = "格拉默·中枢服务端"
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
        create("client") {
            dimension = "edition"
            applicationId = "io.github.auconputer.app"
            buildConfigField("boolean", "IS_HUB_EDITION", "false")
            manifestPlaceholders["appLabel"] = "格拉默·流萤客户端"
            ndk {
                abiFilters += "arm64-v8a"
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
            signingConfig = signingConfigs.getByName("debug")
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.datastore:datastore-preferences:1.1.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Media3 ExoPlayer 后台音视频流式播放
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")

    // 双端共享 Sherpa-ONNX 端侧离线流式 ASR；Hub 端额外叠加 3D-Speaker 本人声纹锁
    implementation(files("libs/sherpa-onnx.aar"))
}
