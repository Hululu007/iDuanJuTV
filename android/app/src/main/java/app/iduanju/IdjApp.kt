package app.iduanju

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.iduanju.core.hongguo.HGPlayerDevice
import app.iduanju.core.hongguo.HongguoClient
import app.iduanju.data.LibraryStore
import app.iduanju.data.SettingsStore

class IdjApp : Application(), coil.ImageLoaderFactory {
    /**
     * 性能第一批-5：Settings 移出 TV Ready 门禁。构造只是 getSharedPreferences("idj")，
     * 但首次读会等 prefs 文件加载完成；它只被播放/详情/设置页消费，首页首帧不需要。
     * 改 lazy 后谁先用谁构造（同步锁保证单例），不再占门禁并发池、也不再有 lateinit 未初始化窗口。
     */
    val settings: SettingsStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { SettingsStore(this) }
    val hongguo: HongguoClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { HongguoClient(filesDir) }
    val hgWebAccount: app.iduanju.data.HongguoWebAccount by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { app.iduanju.data.HongguoWebAccount(this) }
    lateinit var library: LibraryStore
        private set
    /** 未初始化时返回 null（电视端启动是后台分阶段完成的），避免其它模块直接踩 lateinit。 */
    val libraryOrNull: LibraryStore? get() = if (::library.isInitialized) library else null
    lateinit var cms: app.iduanju.data.CMSStore
    /**
     * TVBox 引擎很重（LocalServer、缓存索引、脚本运行时）。电视端只在真正进入 TVBox 时才创建，
     * 避免首页首帧期间被海报的图片策略顺带拉起来；手机/平板仍在 onCreate 里立即创建（行为不变）。
     */
    @Volatile private var tvboxInstance: app.iduanju.tvbox.TVBoxStore? = null
    val tvbox: app.iduanju.tvbox.TVBoxStore
        get() = tvboxInstance ?: synchronized(this) {
            tvboxInstance ?: app.iduanju.tvbox.TVBoxStore(this).also { tvboxInstance = it }
        }
    /** 已经创建的 TVBox 实例；不要在只读场景（如封面图片策略）里为了它触发创建。 */
    val tvboxOrNull: app.iduanju.tvbox.TVBoxStore? get() = tvboxInstance
    /**
     * 电视端入口专用：在 IO 线程创建 TVBox（构造很重），失败以 Result 返回而不是把异常抛到主线程。
     * Compose 组合期绝不能直接读 [tvbox]。
     */
    suspend fun tvboxAsync(): Result<app.iduanju.tvbox.TVBoxStore> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { tvbox } }
    lateinit var plugins: app.iduanju.plugin.PluginStore
        private set
    /** 片源插件账号（扫码登录 / 云端历史与收藏）；首次使用时创建，避免拖慢首帧。 */
    val pluginAccounts: app.iduanju.plugin.PluginAccountManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.plugin.PluginAccountManager(this)
    }
    /**
     * 音乐模块：全部惰性创建。
     * 电视端点播/TVBox/直播是主路径，音乐对象（OkHttp 客户端、音效存储、MediaSession 控制器）
     * 只在首次进入音乐入口时构建，启动阶段零成本。
     */
    // 三个音乐 lazy 委托保留在字段上：退出清理要用 isInitialized 只读探测，不能触发构造。
    private val musicStoreDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.music.AppAudioArbiter.init(this)
        app.iduanju.music.AppAudioArbiter.videoHooks = object : app.iduanju.music.AppAudioArbiter.VideoHooks {
            override fun pauseForMusicTakeover() {
                // 音乐接管音频：正在出声的视频暂停，不销毁解码器。
                app.iduanju.ui.player.GlobalPlayer.pauseForOtherAudio()
            }
        }
        app.iduanju.music.MusicStore(this)
    }
    val musicStore: app.iduanju.music.MusicStore by musicStoreDelegate
    val lxMusicStore: app.iduanju.music.LXMusicSourceStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.music.LXMusicSourceStore(this)
    }
    val musicFreeStore: app.iduanju.music.MusicFreePluginStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.music.MusicFreePluginStore(this)
    }
    private val musicPlayerDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.music.MusicPlayerController(this, musicStore)
    }
    val musicPlayer: app.iduanju.music.MusicPlayerController by musicPlayerDelegate
    /**
     * 音乐栈是否已被真正使用过（只读探测，不会触发 lazy 构造）。
     *
     * 退出 App 时用它决定要不要 shutdown：没进过音乐页的机器不该为了清理而创建整个音乐栈，
     * 否则「退出清理」本身会变成一次额外的初始化开销。
     */
    val musicStackInitialized: Boolean
        get() = musicStoreDelegate.isInitialized() && musicPlayerDelegate.isInitialized()
    /** WebDAV 多端同步（与手机版同协议）；首次使用才创建，未配置时不会初始化。 */
    val webdav: app.iduanju.data.WebDAVSync by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.data.WebDAVSync(this)
    }
    val huangguo: app.iduanju.core.huangguo.HuangguoClient by lazy {
        app.iduanju.core.huangguo.HuangguoClient(filesDir, app.iduanju.huangguo.PrefsMap(this), app.iduanju.huangguo.WebViewCookieJar)
    }
    val updater: app.iduanju.update.AppUpdater by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { app.iduanju.update.AppUpdater(this) }
    /** 内容过滤只影响播放/设置页，不挡首页首帧：惰性构造，Ready 后后台 apply。 */
    val contentFilter: app.iduanju.data.ContentFilterStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        app.iduanju.data.ContentFilterStore(this)
    }

    /** Covers: 黄果 CDNs obfuscate images (AES / XOR) — decoded in an OkHttp interceptor; TVBox covers carry request headers. */
    override fun newImageLoader(): coil.ImageLoader {
        val perf = app.iduanju.performance.DevicePerformanceProfile.current(this)
        return coil.ImageLoader.Builder(this)
        .okHttpClient {
            okhttp3.OkHttpClient.Builder().addInterceptor(app.iduanju.huangguo.CoverDecryptInterceptor)
                .dns(app.iduanju.tvbox.TVBoxPictureGuard).addNetworkInterceptor(app.iduanju.tvbox.TVBoxPictureGuard).build()
        }
        .components { add(app.iduanju.tvbox.TVBoxPictureInterceptor); add(app.iduanju.plugin.PluginImageFetcher.Factory()) }
        .memoryCache {
            coil.memory.MemoryCache.Builder(this)
                .maxSizeBytes(perf.imageMemoryCacheMb * 1024 * 1024)
                .build()
        }
        .diskCache {
            coil.disk.DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(perf.imageDiskCacheMb * 1024 * 1024)
                .build()
        }
        .crossfade(perf.animationsEnabled)
        .build()
    }

    enum class TvStartupState { Loading, Ready, Timeout, Failed }

    // 只有 TV 使用这组启动状态；手机/平板仍走原同步初始化路径。
    var tvStartupState by mutableStateOf(TvStartupState.Loading)
        private set
    var tvStartupMessage by mutableStateOf<String?>(null)
        private set
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initLock = Any()
    private val tvInitExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "idj-tv-init").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private var initGeneration = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashLog()
        val perf = app.iduanju.performance.DevicePerformanceProfile.initialize(this)
        android.util.Log.i("IDJ-Perf", "device tier=${perf.tier} api=${perf.androidApi} totalRam=${perf.totalRamBytes / 1024 / 1024}MB memoryClass=${perf.memoryClassMb}MB lowRam=${perf.lowRamDevice}")
        // 订阅 / 插件的 minAppVersion 校验必须拿到真实版本号，而不是 core 里的兜底常量。
        app.iduanju.core.plugin.PluginManifest.appVersionOverride = BuildConfig.VERSION_NAME.removeSuffix("-android")
        val tv = app.iduanju.ui.components.isTelevision(this)
        if (tv) {
            startTvInitialization()
        } else {
            // 手机/平板：原有同步初始化顺序保持原样；不经过 TV 后台初始化路径。
            settings // 触碰 lazy，保持手机端急切构造语义
            HGPlayerDevice.storageDir = filesDir
            app.iduanju.core.hongguo.HGNet.playerUsesSystemProxy = settings.playerUsesSystemProxy
            HGPlayerDevice.overrideProvider = { settings.playerDeviceOverride()?.let { it } }
            app.iduanju.core.hls.HLSAdFilter.enabled = getSharedPreferences("idj", MODE_PRIVATE).getBoolean("stv.hls.adstrip", true)
            library = LibraryStore(this)
            cms = app.iduanju.data.CMSStore(this)
            tvbox
            plugins = app.iduanju.plugin.PluginStore(this)
            plugins.scheduleAutoUpdateOnStart()
            huangguo
            app.iduanju.core.hls.HLSAdFilter.enabled = settings.adStripEnabled
            // Preserve phone/tablet eager startup behavior for these services.
            hongguo; hgWebAccount; updater
            tvStartupState = TvStartupState.Ready
            scheduleWebDavAutoSync()
        }
    }

    /**
     * 启动后延迟 20 秒再做一次 WebDAV 自动同步（与插件自动更新同一节奏）。
     * 只读 prefs 判断是否启用，未配置时不创建 WebDAVSync，也不占启动带宽。
     */
    fun scheduleWebDavAutoSync() {
        if (!app.iduanju.data.WebDAVSync.autoEnabled(this)) return
        Thread({
            try { Thread.sleep(20_000) } catch (_: InterruptedException) { return@Thread }
            runCatching { kotlinx.coroutines.runBlocking { webdav.autoSyncIfNeeded() } }
        }, "idj-webdav-autosync").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** 切到后台补一次同步；[app.iduanju.data.WebDAVSync.autoSyncIfNeeded] 内部有 90 秒节流与重入保护。 */
    fun syncWebDavOnBackground() {
        if (!app.iduanju.data.WebDAVSync.autoEnabled(this)) return
        Thread({ runCatching { kotlinx.coroutines.runBlocking { webdav.autoSyncIfNeeded() } } },
            "idj-webdav-background").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** 仅 TV 使用：只在启动门禁中准备首页首帧依赖，逐项记录耗时。 */
    private fun initializeTvStores() {
        fun stage(name: String, block: () -> Unit) {
            val started = android.os.SystemClock.elapsedRealtime()
            block()
            android.util.Log.i("IDJ-Startup", "$name ready in ${android.os.SystemClock.elapsedRealtime() - started}ms")
        }
        // 这三个互相无依赖（各自只读自己的 SharedPreferences），并发初始化比串行快得多；
        // 低端盒子上串行多次的 SharedPreferences 首次磁盘读是启动慢的主因之一。
        // settings / contentFilter 已改 lazy 且只在 Ready 后/首次使用时构造（性能第一批-5），
        // 不再占门禁并发池：门禁只剩首页首帧真正依赖的 library / cms / plugins。
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3) { r ->
            Thread(r, "idj-tv-init-pool").apply { priority = Thread.NORM_PRIORITY - 1 }
        }
        try {
            val jobs = listOf(
                pool.submit { stage("library") { library = LibraryStore(this) } },
                pool.submit { stage("cms") { cms = app.iduanju.data.CMSStore(this) } },
                pool.submit { stage("plugins") { plugins = app.iduanju.plugin.PluginStore(this, tvMode = true) } },
            )
            jobs.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        HGPlayerDevice.storageDir = filesDir
        // Keep construction behind lazy properties. Home/feed services initialize after the TV frame is usable.
    }

    /** TV 后台初始化：首帧只显示载入页，配置/插件仓库/QuickJS 预热不阻塞 Activity 主线程。 */
    private fun startTvInitialization() {
        val generation = synchronized(initLock) { initGeneration += 1; initGeneration }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        postStartup(generation, TvStartupState.Loading, null)
        tvInitExecutor.execute {
            try {
                android.util.Log.i("IDJ-Startup", "TV store initialization started")
                initializeTvStores()
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                android.util.Log.i("IDJ-Startup", "TV stores ready in ${elapsed}ms")
                // Publish the first usable frame before background hydration of non-home services.
                postStartup(generation, TvStartupState.Ready, null)
                // 首帧放行之后再做与首帧无关的配置生效与后台维护：
                // 内容过滤规则重建（P0-2 挪出 Ready 门禁）、播放器设置同步、HLS 去广告开关、
                // 插件自动更新、WebDAV 自动同步——任何一项串在门禁里都只会让载入页多转几百毫秒。
                runCatching {
                    val applyStarted = android.os.SystemClock.elapsedRealtime()
                    contentFilter.apply()
                    android.util.Log.i("IDJ-Startup", "content-filter apply in ${android.os.SystemClock.elapsedRealtime() - applyStarted}ms")
                    HGPlayerDevice.storageDir = filesDir
                    app.iduanju.core.hongguo.HGNet.playerUsesSystemProxy = settings.playerUsesSystemProxy
                    HGPlayerDevice.overrideProvider = { settings.playerDeviceOverride()?.let { it } }
                    app.iduanju.core.hls.HLSAdFilter.enabled = settings.adStripEnabled
                }
                runCatching { plugins.scheduleAutoUpdateOnStart() }
                scheduleWebDavAutoSync()
            } catch (e: Throwable) {
                android.util.Log.e("IDJ-Startup", "TV store initialization failed", e)
                postStartup(generation, TvStartupState.Failed, e.message ?: "初始化失败")
            }
        }
        Thread({
            // P2-C：3 秒对低端盒子太紧，会把「正在初始化」误报成超时；P1 收紧到 6 秒——
            // P0/P1 优化后正常冷启动已压到几秒内，6 秒仍未 Ready 就该提示并给重试入口。
            // 真正的失败仍由 startTvInitialization 的异常分支置为 Failed。
            Thread.sleep(6_000)
            synchronized(initLock) { if (generation != initGeneration) return@Thread }
            mainHandler.post {
                synchronized(initLock) { if (generation != initGeneration) return@post }
                if (tvStartupState == TvStartupState.Loading) {
                    tvStartupMessage = "加载超过 6 秒"
                    tvStartupState = TvStartupState.Timeout
                }
            }
        }, "idj-tv-init-watchdog").start()
    }

    private fun postStartup(generation: Int, state: TvStartupState, message: String?) {
        mainHandler.post {
            synchronized(initLock) { if (generation != initGeneration) return@post }
            tvStartupMessage = message
            tvStartupState = state
        }
    }

    /**
     * 崩溃日志捕获：任何线程的未捕获异常都追加写入 filesDir/crash-log.txt（保留最近 5 次），
     * 然后交给系统默认处理（照常崩溃退出）。用于电视盒子上无法 adb 时回收堆栈。
     */
    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val f = java.io.File(filesDir, "crash-log.txt")
                val text = buildString {
                    append("\n===== crash @ ").append(java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
                    append(" thread=").append(t.name).append(" =====\n")
                    append(android.util.Log.getStackTraceString(e))
                }
                // 只保留最近 5 次：超出后砍掉最旧的一半。
                if (f.length() > 512 * 1024) f.writeText(f.readText().substring(f.readText().length / 2))
                f.appendText(text)
                android.util.Log.e("IDJ-Crash", "uncaught on ${t.name}", e)
            }
            previous?.uncaughtException(t, e)
        }
    }

    fun retryTvInitialization() {
        if (app.iduanju.ui.components.isTelevision(this)) startTvInitialization()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        app.iduanju.data.Catalog.trimMemory(level)
        app.iduanju.ui.player.EpisodeCache.trimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            app.iduanju.ui.components.LoadingGate.clear()
            // Coil 的磁盘缓存保留；只释放可重建的 Bitmap 内存。
            runCatching { coil.Coil.imageLoader(this).memoryCache?.clear() }
            app.iduanju.ui.player.PlayerSession.onMemoryPressure(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        app.iduanju.data.Catalog.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        app.iduanju.ui.player.EpisodeCache.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        runCatching { coil.Coil.imageLoader(this).memoryCache?.clear() }
        app.iduanju.ui.components.LoadingGate.clear()
        app.iduanju.ui.player.PlayerSession.onMemoryPressure(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    companion object {
        lateinit var instance: IdjApp
            private set
    }
}
