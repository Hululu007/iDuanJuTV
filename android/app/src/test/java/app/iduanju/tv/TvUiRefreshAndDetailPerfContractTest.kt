package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.54 UI 精简与详情提速契约：
 * - 首页 / 站点 feed 不再显示浮层刷新盘；Telegram 频道页去掉右上角刷新按钮（保留下拉刷新）；
 * - 「开源许可」入口与路由移除，仓库根 LICENSE / THIRD_PARTY_NOTICES.md / licensing 目录保留；
 * - TV 焦点停留 250ms 预取详情（并发 2、单 sid 去重、失败静默），手机端行为不变。
 */
class TvUiRefreshAndDetailPerfContractTest {
    private val site = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/SiteFeedPage.kt")
    private val channel = TvRepo.read("android/app/src/main/java/app/iduanju/tg/ChannelFeedPage.kt")
    private val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")
    private val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
    private val catalog = TvRepo.read("android/app/src/main/java/app/iduanju/data/Catalog.kt")
    private val prefetch = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvPrefetch.kt")

    @Test
    fun feedPagesHaveNoFloatingRefreshIcon() {
        assertTrue("SiteFeedPage 不应再有刷新盘", !site.contains("RefreshDisc"))
        assertTrue(!site.contains("Icons.Rounded.Refresh"))
        assertTrue("ChannelFeedPage 不应再有刷新按钮", !channel.contains("Icons.Filled.Refresh"))
        // 手势刷新本身没有可见图标，保留。
        assertTrue(site.contains("GlassPullToRefresh"))
        assertTrue(channel.contains("GlassPullToRefresh"))
        // 首页主 feed 也没有其它刷新图标。
        assertTrue(!home.contains("Icons.Filled.Refresh"))
        assertTrue(!home.contains("Icons.Rounded.Refresh"))
    }

    @Test
    fun licensesEntryRemoved_butRepoLicenseFilesKept() {
        assertTrue(!profile.contains("\"开源许可\""))
        assertTrue(!root.contains("composable(\"licenses\")"))
        val repoRoot = TvRepo.root.toFile()
        assertTrue(java.io.File(repoRoot, "LICENSE").isFile)
        assertTrue(java.io.File(repoRoot, "THIRD_PARTY_NOTICES.md").isFile)
        assertTrue(java.io.File(repoRoot, "android/licensing").isDirectory)
    }

    @Test
    fun tvFocusPrefetchesDetail_withBoundedConcurrency() {
        assertTrue(home.contains("Modifier.tvPrefetchDetail(s.seriesId)"))
        assertTrue(prefetch.contains("delayMs: Long = 250L"))
        assertTrue(prefetch.contains("if (!LocalTvMode.current) return this"))
        assertTrue(catalog.contains("suspend fun prefetch(sid: String)"))
        assertTrue(catalog.contains("prefetchSlots = java.util.concurrent.Semaphore(2, true)"))
        assertTrue(catalog.contains("prefetchInFlight.add(sid)"))
        assertTrue("预取失败必须静默", catalog.contains("catch (_: Exception)"))
    }

    @Test
    fun detailLoadLogsDuration_forFieldVerification() {
        assertTrue(catalog.contains("IDJ-Perf"))
        assertTrue(catalog.contains("Catalog.load(\$sid)"))
    }
}
