package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务2 契约：TV 启动更快、黑屏期有可见底图；
 * 手机/平板初始化顺序与旧版完全一致（硬规定：其他版不参与修改）。
 */
class TvStartupContractTest {
    private val idjApp = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val mainActivity = TvRepo.read("android/app/src/main/java/app/iduanju/MainActivity.kt")
    private val themes = TvRepo.read("android/app/src/main/res/values/themes.xml")

    /** tg/manga/huangguo 必须是懒加载（TV 首帧不再同步构造）。 */
    @Test
    fun heavyStoresAreLazy() {
        assertTrue(idjApp.contains("val tg: app.iduanju.tg.TGStore by lazy"))
        assertTrue(idjApp.contains("val manga: app.iduanju.manga.MangaStore by lazy"))
        assertTrue(idjApp.contains("val huangguo: app.iduanju.core.huangguo.HuangguoClient by lazy"))
    }

    /** onCreate：手机按旧顺序强制同步；TV 走后台预热线程（含 Coil 预热）。 */
    @Test
    fun tvInitialization_isBackgroundAndPhoneBranchRemainsSync() {
        val body = TvRepo.methodBody(idjApp, "override fun onCreate()")
        assertTrue("TV 必须进入后台初始化", body.contains("startTvInitialization()"))
        assertTrue("手机/平板仍同步构造插件仓库", body.contains("plugins = app.iduanju.plugin.PluginStore(this)"))
        assertTrue("手机/平板仍同步构造 TG/漫画/黄果", body.contains("listOf(tg, manga, huangguo)"))
        val init = TvRepo.methodBody(idjApp, "private fun startTvInitialization()")
        assertTrue("TV 使用独立线程", init.contains("Thread({"))
        assertTrue("TV 初始化线程命名", init.contains("idj-tv-init"))
        assertTrue("关键 store 初始化耗时有日志", init.contains("TV stores ready in "))
        val stores = TvRepo.methodBody(idjApp, "private fun initializeTvStores()")
        assertTrue("关键首帧 store 耗时可见", stores.contains("stage(\"library\")") && stores.contains("stage(\"plugins\")"))
        assertTrue("可选预热不得阻塞首屏", !init.contains("QuickJSEngine().close()"))
        assertTrue("可选预热不得阻塞首屏", !init.contains("coil.Coil.imageLoader(this@IdjApp)"))
        assertTrue("TVBox 实例可判空（只读场景不触发创建）", idjApp.contains("val tvboxOrNull: app.iduanju.tvbox.TVBoxStore?"))
        assertTrue("TVBox 引擎按需创建", idjApp.contains("tvboxInstance ?: app.iduanju.tvbox.TVBoxStore(this).also { tvboxInstance = it }"))
        assertTrue("TV服务对象使用懒加载", idjApp.contains("val hongguo: HongguoClient by lazy") && idjApp.contains("val updater: app.iduanju.update.AppUpdater by lazy"))
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        assertTrue("TVBox 在首屏后后台载入", root.contains("TVBox ready on demand in "))
        assertTrue("TVBox 引擎按需初始化", root.contains("route == \"tvbox\" && hasTvbox && appInstance.tvboxOrNull == null"))
        assertTrue("TV 首页只读状态文件判断页签", root.contains("TVBoxStore.peekHasConfigs(appInstance)"))
        assertTrue("封面图片策略不得拉起 TVBox 引擎", TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxImages.kt").contains("IdjApp.instance.tvboxOrNull"))
        assertTrue("初始化完成才进入主页", init.contains("TvStartupState.Ready"))
    }

    @Test
    fun tvStartup_hasVisibleLoadingTimeoutAndRetry() {
        assertTrue(mainActivity.contains("正在载入..."))
        // P2-C：慢盒子 8 秒后才提示「加载较慢」，3 秒会误报。
        assertTrue(mainActivity.contains("加载较慢，仍在继续"))
        assertTrue(mainActivity.contains("BackHandler(enabled = canRetry, onBack = onRetry)"))
        assertTrue(idjApp.contains("Thread.sleep(8_000)"))
        assertTrue(idjApp.contains("TvStartupState.Timeout"))
        assertTrue(idjApp.contains("TvStartupState.Failed"))
    }

    /** TV 启动窗口立即显示品牌底图；手机主题保持纯色。 */
    @Test
    fun tvWindowShowsStartDrawable() {
        assertTrue(mainActivity.contains("if (tv) window.setBackgroundDrawableResource(R.drawable.tv_start)"))
        // 手机主题不动。
        assertTrue(themes.contains("""<item name="android:windowBackground">#111317</item>"""))
        val drawable = TvRepo.read("android/app/src/main/res/drawable/tv_start.xml")
        assertTrue("底图要与主题同色", drawable.contains("#111317"))
        assertTrue("底图要带应用图标", drawable.contains("@mipmap/ic_launcher"))
    }
    @Test
    fun pythonTvBoxRuntimeCanBeBuiltAsTvDependencySet() {
        val gradle = TvRepo.read("android/app/build.gradle.kts")
        val pythonRuntime = TvRepo.read("android/app/src/python/java/app/iduanju/tvbox/runtime/PyRuntime.kt")
        val fallback = TvRepo.read("android/app/src/nopython/java/app/iduanju/tvbox/runtime/PyRuntime.kt")
        assertTrue(gradle.contains("idj.python") && gradle.contains("Chaquopy"))
        assertTrue(gradle.contains("wang.harlon.quickjs:wrapper-android:3.2.3"))
        assertTrue(gradle.contains("com.google.code.gson:gson:2.11.0"))
        assertTrue(pythonRuntime.contains("const val INCLUDED = true"))
        assertTrue(fallback.contains("const val INCLUDED = false"))
        assertTrue(gradle.contains("com.chaquo.python"))
    }

}
