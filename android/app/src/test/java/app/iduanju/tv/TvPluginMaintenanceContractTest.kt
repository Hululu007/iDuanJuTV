package app.iduanju.tv

import app.iduanju.plugin.PluginStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务回归契约：首页站点切换、插件管理焦点、扫码搜索、启动自动更新、订阅类型屏蔽。
 * 源码断言保证关键调用链不被改回去；纯逻辑断言直接验证类型过滤。
 */
class TvPluginMaintenanceContractTest {
    private val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
    private val plugins = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginsScreen.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")
    private val search = TvRepo.read("android/app/src/main/java/app/iduanju/ui/search/SearchScreen.kt")
    private val store = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginStore.kt")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")

    @Test
    fun tvHomeChannelsUseTheirOwnPageIndex() {
        assertTrue(home.contains("var tvPage by rememberSaveable { mutableIntStateOf(0) }"))
        assertTrue(home.contains("if (isTvMode) tvPage = it else scope.launch { pager.animateScrollToPage(it) }"))
        assertTrue(home.contains("if (pages.isNotEmpty() && tvPage > pages.lastIndex) tvPage = pages.lastIndex"))
        assertTrue(home.contains("val page = pages.getOrNull(tvIndex) ?: pages.first()"))
    }

    @Test
    fun tvProfileAndPluginRowsAreReachable() {
        assertTrue("TV 首屏直接放扩展与插件", profile.contains("if (isTv) item(\"manage\", \"group\")"))
        // 第 4 批：首焦点改为「等插件行挂载后落点」，不再 8 次 × 120ms 盲重试。
        assertTrue(profile.contains("landing.land(listOf(\"profile:plugins\" to tvFirstFocus))"))
        assertTrue("插件行必须登记挂载 key", profile.contains("anchorKey = \"profile:plugins\""))
        assertTrue("插件行需要回调确认已聚焦", profile.contains("onTvFocus = onPluginFocus"))
        assertTrue("已安装插件整行可聚焦", plugins.contains("focusRequester = if (isTv) req else null"))
        assertTrue(plugins.contains("focusUp = if (isTv && req != null) keyNeighbor(tvInstalledKeys"))
    }

    @Test
    fun tvSearchHasQrInput() {
        assertTrue(TvRepo.exists("android/app/src/main/java/app/iduanju/ui/search/QrSearch.kt"))
        val qr = TvRepo.read("android/app/src/main/java/app/iduanju/ui/search/QrSearch.kt")
        assertTrue(qr.contains("class QrSearchServer"))
        assertTrue(qr.contains("class QrSearchDialog") || qr.contains("fun QrSearchDialog("))
        assertTrue(qr.contains("server.stop()"))
        assertTrue(search.contains("QrSearchServer()"))
        assertTrue(search.contains("QrSearchDialog(srv"))
    }

    @Test
    fun startupAutoUpdateIsBackgroundAndMainThreadSafe() {
        assertTrue(store.contains("private fun <T> onMain(block: () -> T): T"))
        assertTrue(store.contains("fun scheduleAutoUpdateOnStart()"))
        assertTrue(store.contains("AtomicBoolean(false)"))
        // P2-C：延迟按设备档位（低端 45s / 中端 30s / 高端 20s），仍在后台让出启动阶段。
        assertTrue("自动更新让出启动阶段（按档位延迟）", store.contains("Thread.sleep(delayMs)") && store.contains("delayMs"))
        assertTrue(store.contains("priority = Thread.MIN_PRIORITY"))
        assertEquals("手机与 TV 两条初始化路径都要启动检查",
            2, Regex("plugins\\.scheduleAutoUpdateOnStart\\(\\)").findAll(app).count())
    }

    @Test
    fun hiddenSubscriptionTypesNeverOfferInstall() {
        assertFalse(PluginStore.subscriptionEntryVisible("novel"))
        assertTrue("音乐插件在插件管理显示安装/开关", PluginStore.subscriptionEntryVisible("music"))
        assertFalse(PluginStore.subscriptionEntryVisible("comic"))
        assertFalse(PluginStore.subscriptionEntryVisible("book"))
        assertFalse(PluginStore.subscriptionEntryVisible(null, "小说大全"))
        assertTrue(PluginStore.subscriptionEntryVisible(null, "My Music"))
        assertTrue(PluginStore.subscriptionEntryVisible(null, "QQ音乐"))
        assertFalse(PluginStore.subscriptionEntryVisible(null, "xx", "com.example.comic.reader"))
        // 显式 type 优先：视频站名字里带「漫画」也不能误杀。
        assertTrue(PluginStore.subscriptionEntryVisible("video", "漫画改编短剧"))
        assertTrue(PluginStore.subscriptionEntryVisible("shortdrama", "都市"))
        assertTrue(PluginStore.subscriptionEntryVisible(null, "影视大全"))
    }
}
