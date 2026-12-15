plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.yuantv.live"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yuantv.live"
        minSdk = 23          // Android 6.0，覆盖老盒子
        targetSdk = 35
        versionCode = 1       // ★ 1.0.0 正式发布版（此前 2.7.x 为内部开发版）
        versionName = "1.0.0"
    }

    /**
     * ★ 0.6.0：签名固定在仓库里，不再用 AGP 自动生成的 debug.keystore。
     * GitHub Actions 每次是全新 runner，自动生成的 keystore 会变 → 覆盖装报
     * INSTALL_FAILED_UPDATE_INCOMPATIBLE → 一卸载，源配置和「上次看到哪个台」全没了。
     * 对老人最麻烦的正是这一种。debug / release 共用同一份，覆盖装永远不丢配置。
     *
     * 这是自用签名、随源码公开：别人也能签一个同包名的包。只装自己编译出来的 APK，
     * 不要分发到公开渠道；要正式分发请换成自己的私有 keystore（见构建与安装.md）。
     */
    signingConfigs {
        create("selfUse") {
            storeFile = file("yuantv-debug.keystore")
            storePassword = "yuantvdebug"
            keyAlias = "yuantv"
            keyPassword = "yuantvdebug"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("selfUse")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("selfUse")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.material3:material3")
    // VsTV 风格工具栏的线性图标（链接/列表/画面/齿轮/房子/扫码等）
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    // 刻意不依赖 Leanback / Compose for TV 的焦点框架：
    // 整机只有 ← → ↑ ↓ OK，焦点由 BootViewModel 自己管，标准 LazyColumn 足够，
    // 依赖更少、老盒子更轻、云编译也不容易因 TV 库版本漂而失败。

    // 播放：Media3 ExoPlayer（HLS / 单播）
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.0")
    implementation("androidx.media3:media3-ui:1.9.0")
    // 「软解优先」默认用设备自带的软件解码器（OMX.google / c2.android）。
    // 若盒子连 MP2 / AC-3 / DTS 的软解都没有，诊断页会给出「有画面没声音风险」，
    // 这时再打开 FFmpeg 扩展即可（FireflyTV 踩过的坑）：
    // implementation("com.github.nextlib:media3ext:1.10.0-0.12.1")

    // 秒开加载器：短超时 HTTP + 设置持久化
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // 电视端本地生成二维码（纯 Java、无联网、不把源地址发给任何第三方）
    implementation("com.google.zxing:core:3.5.3")
}
