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

    /** 手机/平板残留的 tg/manga 已删除；TV 只保留黄果懒加载。 */
    @Test
    fun heavyStoresAreLazy() {
        assertTrue(idjApp.contains("val huangguo: app.iduanju.core.huangguo.HuangguoClient by lazy"))
        assertTrue("TG / 漫画 UI 已清理", !java.io.File("android/app/src/main/java/app/iduanju/tg").exists())
        assertTrue("TG / 漫画 UI 已清理", !java.io.File("android/app/src/main/java/app/iduanju/manga").exists())
        assertTrue(idjApp.contains("val huangguo: app.iduanju.core.huangguo.HuangguoClient by lazy"))
    }

    /** onCreate：手机按旧顺序强制同步；TV 走后台预热线程（含 Coil 预热）。 */
    @Test
    fun tvInitialization_isBackgroundAndPhoneBranchRemainsSync() {
        val body = TvRepo.methodBody(idjApp, "override fun onCreate()")
        assertTrue("TV 必须进入后台初始化", body.contains("startTvInitialization()"))
        assertTrue("手机/平板仍同步构造插件仓库", body.contains("plugins = app.iduanju.plugin.PluginStore(this)"))
        assertTrue("手机/平板分支已同步构造黄果", body.contains("huangguo"))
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
        // P2-C：慢盒子 6 秒后才提示「加载较慢」，3 秒会误报（P1 收紧，P0/P1 优化后 8 秒过宽）。
        assertTrue(mainActivity.contains("加载较慢，仍在继续"))
        assertTrue(mainActivity.contains("BackHandler(enabled = canRetry, onBack = onRetry)"))
        assertTrue(idjApp.contains("Thread.sleep(6_000)"))
        assertTrue(idjApp.contains("TvStartupState.Timeout"))
        assertTrue(idjApp.contains("TvStartupState.Failed"))
    }

    /** TV 启动窗口立即显示品牌底图；手机主题保持纯色。 */
    @Test
    fun tvWindowShowsStartDrawable() {
        assertTrue(mainActivity.contains("if (tv) window.setBackgroundDrawableResource(R.drawable.tv_start)"))
        // 手机主题不动。
        assertTrue(themes.contains("""<item name="android:windowBackground">#141414</item>"""))
        val drawable = TvRepo.read("android/app/src/main/res/drawable/tv_start.xml")
        assertTrue("底图要与炭灰橙光主题同色", drawable.contains("#141414"))
        assertTrue("底图要带应用图标", drawable.contains("@drawable/launch_logo"))
        // @mipmap/ic_launcher 在 API 26+ 是 adaptive-icon XML：layer-list/Compose 加载会崩，
        // 启动页必须引用位图 launch_logo。
        assertTrue("启动页图标必须是位图", !drawable.contains("android:drawable=\"@mipmap/ic_launcher\""))
        assertTrue("载入页图标必须是位图", !mainActivity.contains("painterResource(R.mipmap.ic_launcher)"))
        assertTrue(mainActivity.contains("painterResource(R.drawable.launch_logo)"))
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
        // Python 站点常用依赖必须进入 Chaquopy pip 清单，WebHTV 式声明依赖才可直接运行。
        for (pip in listOf("cachetools", "fake_useragent<2", "m3u8", "websocket-client", "js2py", "html5lib==1.1", "lxml_html_clean",
            "chardet", "json5", "simplejson", "demjson3", "PyExecJS", "rsa", "pyDes", "base58", "parsel", "httpx", "Pillow", "qrcode")) {
            assertTrue("Python pip 依赖缺失：$pip", gradle.contains(pip))
        }
        val spiderPy = TvRepo.read("shared/tvbox/py/base/spider.py")
        val runnerPy = TvRepo.read("shared/tvbox/py/idj_runner.py")
        assertTrue("Spider 需支持依赖缓存与 URL/相对名加载", spiderPy.contains("_DEP_CACHE") && spiderPy.contains("__spider_url__"))
        assertTrue("Runner 需在 init 前加载 getDependence()", runnerPy.contains("getDependence"))
        // _idj_host.py 按类名反射 PyHost，R8 改名会让 Python 站点整体失败
        val proguard = TvRepo.read("android/app/proguard-rules.pro")
        assertTrue("PyHost 必须 keep 原名", proguard.contains("-keep class app.iduanju.tvbox.runtime.PyHost"))
        assertTrue("org.json 必须 keep 原名", proguard.contains("-keep class org.json.**"))
        // Chaquopy 同进程启动失败不可重试：必须清缓存+重启自愈，不裸抛英文错误
        assertTrue("Python 启动失败需自愈", pythonRuntime.contains("restartProcess") && pythonRuntime.contains("deleteRecursively"))
    }

}
