plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.qingying.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.qingying.tv"
        minSdk = 21        // 覆盖 Android 5.0+ 的绝大多数电视盒子
        targetSdk = 34
        versionCode = 21
        versionName = "1.7.2"
        vectorDrawables.useSupportLibrary = true
    }

    // release 签名凭据只接受工程外的来源，避免明文密钥随工程外发/入库：
    //   1) 环境变量 TVLIVE_STORE_FILE / TVLIVE_STORE_PASS / TVLIVE_KEY_ALIAS / TVLIVE_KEY_PASS（CI 推荐）
    //   2) 用户级 ~/.gradle/gradle.properties（本机开发，工程目录之外的全局配置）
    // findProperty 会同时读到以上两处，但读不到被 .gitignore 排除的工程内文件。
    fun signingProp(name: String): String? =
        System.getenv(name) ?: rootProject.findProperty(name)?.toString()?.takeIf { it.isNotBlank() }

    val releaseStoreFile = signingProp("TVLIVE_STORE_FILE")?.let { file(it) }
    val releaseSigningReady = releaseStoreFile?.exists() == true &&
        listOf("TVLIVE_STORE_PASS", "TVLIVE_KEY_ALIAS", "TVLIVE_KEY_PASS")
            .all { signingProp(it) != null }

    signingConfigs {
        create("release") {
            if (releaseSigningReady) {
                storeFile = releaseStoreFile
                storePassword = signingProp("TVLIVE_STORE_PASS")
                keyAlias = signingProp("TVLIVE_KEY_ALIAS")
                keyPassword = signingProp("TVLIVE_KEY_PASS")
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
            // 凭据齐全才签名；缺失时保持未签名，绝不静默产出“看起来正常”的无签名 release
            signingConfig = if (releaseSigningReady) signingConfigs.getByName("release") else null
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES")
        }
    }
}

dependencies {
    // Kotlin / 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // AndroidX 基础
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // 播放器：Media3 ExoPlayer（HLS 支持）
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // FFmpeg 软解扩展（预编译 AAR，含 MP2/AC-3/E-AC-3/DTS/TrueHD 解码器）
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1")

    // 单元测试（纯函数：解析/归一化/时间）
    testImplementation("junit:junit:4.13.2")

    // 网络
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 频道 logo 加载
    implementation("io.coil-kt:coil:2.7.0")
}

