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
        // 升版只改 build.gradle.kts 一处：这里解析版本号做比较，避免每次发版都要改断言。
        val name = Regex("""versionName = "(\d+)\.(\d+)\.(\d+)-android"""").find(gradle)
        assertTrue("必须在 build.gradle.kts 声明 x.y.z-android 版本", name != null)
        val (major, minor, patch) = name!!.groupValues.drop(1).map { it.toInt() }
        val comparable = major * 10_000 + minor * 100 + patch
        assertTrue("订阅要求 1.6.51+，TV 版本必须更高：$major.$minor.$patch", comparable > 10_651)
        val code = Regex("""versionCode = (\d+)""").find(gradle)?.groupValues?.get(1)?.toIntOrNull()
        assertTrue("versionCode 必须与发布版本同步递增", code != null && code >= 1_656)
    }

    @Test
    fun tvHomeDoesNotUseFlickerPronePager() {
        assertTrue("TV 分支单独渲染当前页", home.contains("if (isTvMode) {"))
        assertTrue("手机/平板 Feed 分页保留", home.contains("} else HorizontalPager(pager, Modifier.fillMaxSize()"))
    }

    @Test
    fun pluginsRemoteUsesSafeNeighboursAndBackHandler() {
        // 焦点只在同一 LazyColumn item 内显式串联；跨分组交给默认空间搜索，避免未组合的
        // FocusRequester 让焦点卡死。
        assertTrue(plugins.contains("fun keyNeighbor(keys: List<String>, key: String, step: Int)"))
        assertTrue(plugins.contains("fun chainNeighbor(list: List<FocusRequester>, item: FocusRequester, step: Int)"))
        assertTrue("不得恢复全局环形焦点链", !plugins.contains("tvFocusChain"))
        // 第 2 批起「从网址添加」改用 QrInputServer，弹层存在性收敛成 qrOpen 一个占位状态。
        assertTrue(plugins.contains("val qrOpen = qrImport != null || qrInput != null"))
        assertTrue(plugins.contains("BackHandler(enabled = isTv && (dialog != null || removing != null || qrOpen))"))
        assertTrue(plugins.contains("BackHandler(enabled = isTv && dialog == null && removing == null && !qrOpen) { onBack() }"))
    }
}
