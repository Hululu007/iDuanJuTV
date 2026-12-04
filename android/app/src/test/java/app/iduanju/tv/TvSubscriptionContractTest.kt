package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 订阅/遥控回归契约：
 * - minAppVersion 校验必须使用真实应用版本，不能停在 core 的兜底常量；
 * - 首页遥控焦点不能被 HorizontalPager 的“聚焦即翻页”拉走；
 * - 插件页方向键使用环形邻居查找，且返回键不依赖当前焦点。
 */
class TvSubscriptionContractTest {
    private val manifest = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/plugin/PluginManifest.kt")
    private val host = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/plugin/PluginHost.kt")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val gradle = TvRepo.read("android/app/build.gradle.kts")
    private val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
    private val plugins = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginsScreen.kt")

    @Test
    fun minAppVersionCheckUsesRuntimeAppVersion() {
        assertTrue(manifest.contains("var appVersionOverride: String? = null"))
        assertTrue(manifest.contains("fun currentAppVersion(): String"))
        assertTrue(manifest.contains("fun problems(appVersion: String = currentAppVersion())"))
        assertTrue("host.version 也必须报告真实版本", host.contains("PluginManifest.currentAppVersion()"))
        assertTrue("启动时注入 build 版本", app.contains("PluginManifest.appVersionOverride = BuildConfig.VERSION_NAME.removeSuffix(\"-android\")"))
    }

    @Test
    fun tvBuildAdvertisesVersionAbove1_6_51() {
        assertTrue("订阅要求 1.6.51+，TV 版本必须更高", gradle.contains("versionCode = 1653"))
        assertTrue(gradle.contains("versionName = \"1.6.53-android\""))
    }

    @Test
    fun tvHomeDoesNotUseFlickerPronePager() {
        assertTrue("TV 分支单独渲染当前页", home.contains("if (isTvMode) {"))
        assertTrue("TV 下不再组合 HorizontalPager", home.contains("} else HorizontalPager(pager, Modifier.fillMaxSize().nestedScroll(feedScrollConnection)"))
    }

    @Test
    fun pluginsRemoteUsesSafeNeighboursAndBackHandler() {
        // 焦点只在同一 LazyColumn item 内显式串联；跨分组交给默认空间搜索，避免未组合的
        // FocusRequester 让焦点卡死。
        assertTrue(plugins.contains("fun keyNeighbor(keys: List<String>, key: String, step: Int)"))
        assertTrue(plugins.contains("fun chainNeighbor(list: List<FocusRequester>, item: FocusRequester, step: Int)"))
        assertTrue("不得恢复全局环形焦点链", !plugins.contains("tvFocusChain"))
        assertTrue(plugins.contains("BackHandler(enabled = isTv && (dialog != null || removing != null || qrImport != null))"))
        assertTrue(plugins.contains("BackHandler(enabled = isTv && dialog == null && removing == null && qrImport == null) { onBack() }"))
    }
}
