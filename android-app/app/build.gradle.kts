plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.auconputer.app"
    compileSdk = 37

    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a") }
        applicationId = "io.github.auconputer.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 60
        versionName = "6.0.0"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("hub") {
            dimension = "edition"
            applicationId = "io.github.auconputer.hub"
            buildConfigField("boolean", "IS_HUB_EDITION", "true")
            manifestPlaceholders["appLabel"] = "my_au_nas · Hub"
        }
        create("client") {
            dimension = "edition"
            applicationId = "io.github.auconputer.app"
            buildConfigField("boolean", "IS_HUB_EDITION", "false")
            manifestPlaceholders["appLabel"] = "my_au_nas"
        }
    }

    val releaseStoreFile = System.getenv("RELEASE_STORE_FILE") ?: findProperty("RELEASE_STORE_FILE")?.toString()
    val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: findProperty("RELEASE_STORE_PASSWORD")?.toString()
    val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: findProperty("RELEASE_KEY_ALIAS")?.toString()
    val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: findProperty("RELEASE_KEY_PASSWORD")?.toString()
    val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank() &&
        file(releaseStoreFile).exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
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
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("WARN: 未配置 RELEASE_STORE_FILE 正式签名，当前回退至 debug 签名（仅供本地开发/平滑覆盖）")
                signingConfigs.getByName("debug")
            }
        }
    }

    packaging {
        // 单 APK 免 Termux：解压 src/hub/jniLibs/arm64-v8a/ 下的 libgrammer_hub_server.so / libopenlist.so
        // 到可执行的 nativeLibraryDir（目录为空时不影响构建）
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "org/bouncycastle/pqc/**"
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

    // JVM 单元测试（ConfigBackupCodec 加解密往返等）
    testImplementation("junit:junit:4.13.2")

    // 客户端专属：图库缩略图加载 & Media3 ExoPlayer 后台音视频流式播放（Hub 服务端完全不引入）
    "clientImplementation"("io.coil-kt:coil-compose:2.7.0")
    "clientImplementation"("com.tom-roush:pdfbox-android:2.0.27.0")
    "clientImplementation"("androidx.media3:media3-exoplayer:1.5.1")
    "clientImplementation"("androidx.media3:media3-ui:1.5.1")
    "clientImplementation"("androidx.media3:media3-session:1.5.1")
}
