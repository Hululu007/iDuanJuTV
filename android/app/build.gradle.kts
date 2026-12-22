plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// TVBox Python sites need the embedded interpreter (wheels are fetched at build time).
// 默认开启：所有构建 / 测试包 / 发布包都必须带 Python（AGENTS.md §8.6.1 硬性约束）。
// 仅在明确声明「不带 Python」时用 -Pidj.python=false 关闭。
val withPython = providers.gradleProperty("idj.python").orNull != "false"
if (withPython) apply(plugin = "com.chaquo.python")

android {
    // TVBox test cases: debug build assets only, never a Release artifact.
    sourceSets.getByName("debug").assets.srcDir("../test-assets")
    sourceSets.getByName("androidTest").assets.srcDir("../test-assets")

    namespace = "app.iduanju"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.iduanju"
        minSdk = 26
        targetSdk = 35
        versionCode = 1660
        versionName = "1.6.60-android"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Chaquopy requires an explicit ABI list (each one costs about 17 MB): ARM by default, emulators with
        // -Pidj.abis=arm64-v8a,armeabi-v7a,x86_64. Without Python every ABI of the native dependencies is packaged.
        if (withPython) ndk { abiFilters += providers.gradleProperty("idj.abis").orElse("arm64-v8a,armeabi-v7a").get().split(',').map { it.trim() } }
    }
    signingConfigs {
        create("distribution") {
            val path = System.getenv("ANDROID_KEYSTORE_PATH")
            if (!path.isNullOrBlank()) {
                storeFile = file(path)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEYSTORE_ALIAS") ?: "iduanju"
                keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            // P2-A：R8 压缩 + 资源裁剪。release 是唯一发布形态，debug 保持不压缩以维持开发迭代速度。
            // 反射边界（TVBox csp jar / QuickJS JNI / Chaquopy / FFmpeg 扩展渲染器）见 proguard-rules.pro。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (System.getenv("ANDROID_KEYSTORE_PATH").isNullOrBlank()) "debug" else "distribution")
        }
        // QA release 形态：与 release 同 R8/资源裁剪，包名后缀 .idjqa 与正式版并行安装不丢配置；
        // debug 签名仅供真机验收量测（体积/启动与正式版同口径），不作发布包。
        create("qa") {
            initWith(getByName("release"))
            applicationIdSuffix = ".idjqa"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        debug {
            // Opt-in parallel QA install; never re-sign/uninstall or overwrite the owner's existing app.
            when (providers.gradleProperty("idjIsolatedQa").orNull) {
                "true" -> applicationIdSuffix = ".idjqa"
                "mac" -> applicationIdSuffix = ".idjqamac" // separate local signer; preserve existing QA/user apps
            }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true; compose = true }
    lint {
        // lifecycle 2.9.x (pulled by backdrop/Compose 1.9) lint detector crashes under AGP 8.7.3 Kotlin Analysis API
        disable += "NullSafeMutableLiveData"
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    // 推荐插件: the same .idjplugin bundles the iOS app ships (STV/Resources/Plugins), copied at build time
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/idj-assets"))
    sourceSets["main"].java.srcDir(if (withPython) "src/python/java" else "src/nopython/java")
}
// The script runtimes are shared with iOS (shared/tvbox); ios_site is the iOS-only replacement for the pip packages below.
val copyTVBoxScripts by tasks.registering(Sync::class) {
    from(rootProject.file("../shared/tvbox/js"))
    into(layout.buildDirectory.dir("generated/idj-assets/tvbox/js"))
}
val copyTVBoxPython by tasks.registering(Sync::class) {
    from(rootProject.file("../shared/tvbox/py")) { exclude("ios_site/**", "**/__pycache__/**") }
    from("src/python/py")
    into(layout.buildDirectory.dir("generated/tvbox-py"))
}
if (withPython) {
    extensions.configure<com.chaquo.python.ChaquopyExtension> {
        defaultConfig {
            // newest Python with wheels for both 32- and 64-bit ARM
            version = "3.11"
            // 覆盖 TVBox Python 站点常用依赖；WebHTV 式 getDependence/loadModule 也依赖这些纯 Python 包。
            pip {
                listOf(
                    "requests", "lxml", "pycryptodome", "pyquery", "cssselect<1.6", "beautifulsoup4", "soupsieve<2.8",
                    "cachetools", "fake_useragent<2", "m3u8", "websocket-client", "js2py", "html5lib==1.1",
                    "lxml_html_clean",
                    // py 依赖全部加上（池田要求）：TVBox Python 站点常见 import 全覆盖，
                    // 与 iOS ios_site 清单对齐（chardet/json5/simplejson）再补站点常用纯 Python 包
                    "chardet", "json5", "simplejson", "demjson3", "PyExecJS", "rsa", "pyDes", "base58",
                    "w3lib<2.3", "parsel", "httpx", "Pillow", "qrcode",
                ).forEach { install(it) }
            }
        }
        sourceSets.getByName("main") { setSrcDirs(listOf(layout.buildDirectory.dir("generated/tvbox-py").get().asFile)) }
    }
    tasks.configureEach { if (name.contains("Python") && name != "copyTVBoxPython") dependsOn(copyTVBoxPython) }
}
val copySharedLicenses by tasks.registering(Sync::class) {
    from(rootProject.file("../licensing")) { include("HGCurrentPlayer-*", "FFmpeg-LGPL-2.1.txt") }
    into(layout.buildDirectory.dir("generated/idj-assets/licenses"))
}
tasks.named("preBuild") { dependsOn(copySharedLicenses, copyTVBoxScripts, copyTVBoxPython) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core"))
    // Baseline Profile 运行时安装（侧载包靠它在首启后编译启动路径）
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    // TVBox sources: DASH / SmoothStreaming / RTSP / RTMP, picked by format or content type
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-datasource-rtmp:1.5.1")
    // OkHttp (HTTP/2) for player requests: some CDNs behind Cloudflare 403 HttpURLConnection (HTTP/1.1 only)
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    // Haze (Apache-2.0): backdrop blur for sticky bars/sheets
    implementation("dev.chrisbanes.haze:haze:1.5.0")
    // AndroidLiquidGlass (Apache-2.0): liquid glass backdrop refraction & vibrancy for floating navigation
    implementation("io.github.kyant0:backdrop:1.0.0")
    // ZXing core (Apache-2.0): TV add-by-URL QR generation; TV shows a QR instead of using its camera.
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    // Host API of TVBox jars (com.github.catvod.utils.Json and jars compiled against the host's gson)
    implementation("com.google.code.gson:gson:2.11.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

android.sourceSets.getByName("androidTest").assets.srcDir("../../shared/tvbox")
