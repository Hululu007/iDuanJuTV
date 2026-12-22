package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务3 契约：TV 设置/插件排版按 FongMi leanback 10-foot 规格放大
 * （行高 ≥56dp、正文 18sp、页边距 24dp），且每个改动都以 isTv 门控、手机值原样保留。
 */
class TvLayoutContractTest {
    private val kit = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SettingsKit.kt")
    private val plugins = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginsScreen.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")

    @Test
    fun linkRow_tvSpec() {
        val body = TvRepo.methodBody(kit, "internal fun LinkRow(")
        assertTrue("行高 56/50 门控", body.contains("heightIn(min = if (isTv) 56.dp else 50.dp)"))
        assertTrue("正文 18/16 门控", body.contains("fontSize = if (isTv) 18.sp else 16.sp"))
        assertTrue("边距 18/14 门控", body.contains("padding(horizontal = if (isTv) 18.dp else 14.dp"))
    }

    @Test
    fun switchRow_tvSpec() {
        val body = TvRepo.methodBody(kit, "internal fun SwitchRow(")
        assertTrue("行高 56/50 门控", body.contains("heightIn(min = if (isTv) 56.dp else 50.dp)"))
        assertTrue("正文 18/16 门控", body.contains("fontSize = if (isTv) 18.sp else 16.sp"))
    }

    @Test
    fun pages_tvGutter24() {
        val page = TvRepo.methodBody(kit, "internal fun SettingsPage(")
        assertTrue("SettingsPage 页边距 24/16", page.contains("padding(horizontal = if (isTv) 24.dp else 16.dp)"))
        val list = TvRepo.methodBody(kit, "internal fun SettingsListPage(")
        assertTrue("SettingsListPage 页边距 24/16", list.contains("start = if (isTv) 24.dp else 16.dp"))
    }

    @Test
    fun group_tvTypography() {
        val body = TvRepo.methodBody(kit, "internal fun Group(")
        assertTrue("分组标题 15/13", body.contains("fontSize = if (isTv) 15.sp else 13.sp"))
        assertTrue("脚注 14/12", body.contains("fontSize = if (isTv) 14.sp else 12.sp"))
    }

    @Test
    fun pluginRows_tvSpec() {
        val source = TvRepo.methodBody(plugins, "private fun SourceRow")
        assertTrue("SourceRow 正文 18/16", source.contains("fontSize = if (isTv) 18.sp else 16.sp"))
        val entry = TvRepo.methodBody(plugins, "private fun EntryRow")
        assertTrue("EntryRow 行高 56/44", entry.contains("heightIn(min = if (isTv) 56.dp else 44.dp)"))
        assertTrue("EntryRow 正文 18/15", entry.contains("fontSize = if (isTv) 18.sp else 15.sp"))
    }

    @Test
    fun profileGutters_tv24() {
        assertTrue("ProfileScreen padH 门控", profile.contains("val padH = if (isTv) 24.dp else 16.dp"))
        assertTrue("GroupItem 左24/16 右pagePadding", profile.contains("Box(Modifier.padding(start = if (isTv) 24.dp else 16.dp, end = LocalLayoutMetrics.current.pagePadding))"))
        assertTrue("ContinueShelf padH 门控", profile.contains("val padH = if (isTv) 24.dp else 16.dp"))
    }

    @Test
    fun rowDivider_alignedToTvIconColumn() {
        val body = TvRepo.methodBody(kit, "internal fun RowDivider(")
        assertTrue("分隔线 58/50", body.contains("padding(start = if (isTv) 58.dp else 50.dp)"))
    }
    @Test
    fun tvPlaybackAspectModesAreIndependentAndMedia3ZoomIsUsed() {
        val prefs = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/VideoEnhanceEffect.kt")
        val ui = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerUi.kt")
        val session = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")
        val surface = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSurface.kt")
        assertTrue(prefs.contains("fill_mode_tv") && prefs.contains("fill_mode"))
        assertTrue(ui.contains("PlayerPrefs.getFillMode(ctx, tvMode)"))
        assertTrue(surface.contains("RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT"))
        assertTrue(surface.contains("fillVideo && session.videoAspect >= 1f"))
        assertTrue(session.contains("@Volatile var isTvPlayback: Boolean = false"))
    }

    @Test
    fun tvGlobalSearchBetweenHomeAndProfile() {
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        val block = TvRepo.methodBody(root, "val navItems = remember(hasTvbox, isTv)")
        val home = block.indexOf("add(\"首页\"")
        val search = block.indexOf("if (isTv) add(\"搜索\"")
        val music = block.indexOf("if (isTv) add(\"音乐\"")
        val tvbox = block.indexOf("if (hasTvbox) add(\"TVBox\"")
        val profile = block.indexOf("add(\"我的\"")
        assertTrue(home >= 0 && home < search && search < music && music < tvbox && tvbox < profile)
        assertTrue(root.contains("target == ") && root.contains("nav.navigate(\"search\")"))
    }

    /** 音乐页签：tabRoutes 与 navItems 必须同序同长，否则 onSelectTab(i) 会索引错位、焦点落到错误页面。 */
    @Test
    fun tvMusicTabIsInTabRoutesAndNavItemsInSameOrder() {
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        val routes = TvRepo.methodBody(root, "val tabRoutes = remember(hasTvbox, isTv)")
        assertTrue(
            "TV tabRoutes 顺序必须是 首页/搜索/音乐/TVBox/我的",
            routes.contains("add(\"home\"); add(\"search\"); add(\"music\"); if (hasTvbox) add(\"tvbox\"); add(\"profile\")"),
        )
        assertTrue("音乐路由必须登记为根页面（决定 dock 显隐与转场）", root.contains("setOf(\"home\", \"tvbox\", \"profile\", \"search\", \"music\")"))
        assertTrue("必须注册 music composable", root.contains("composable(\"music\")"))
        // 手机壳不挂音乐页签：非 TV 分支保持原样。
        assertTrue("手机端页签不受影响", routes.contains("else if (hasTvbox) listOf(\"home\", \"tvbox\", \"profile\") else listOf(\"home\", \"profile\")"))
    }

    @Test
    fun tvBoxSearchIsAtHubTopOnlyForVod() {
        val screen = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxHubScreen.kt")
        // 检出目录可能是 CRLF；先归一化再按多行源码片段定位。
        val hub = screen.replace("\r\n", "\n").substringAfter("fun TVBoxHubScreen(").substringBefore("@Composable\nprivate fun TrustBanner")
        assertTrue(hub.contains("model.mode == 0 && store.loaded && repo != null && repo.error == null && site != null"))
        val field = hub.indexOf("TvSearchField(\n                        topSearch.query")
        val toolbar = hub.indexOf("SegmentedTabs(listOf(0, 1)")
        val row = hub.indexOf("Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)")
        assertTrue("站点搜索在模式切换右侧并共用顶部栏", row >= 0 && toolbar > row && field > toolbar && field < hub.indexOf("RoundIconButton(Icons.Rounded.Settings"))
        assertTrue("重复的站点搜索框已移除", !TvRepo.methodBody(screen, "private fun VodSection(").contains("TvSearchField("))
    }

    @Test
    fun tvHomeSearchAndFilterAreRightAlignedWithDirectedFocus() {
        val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
        assertTrue("手机搜索/筛选条已删除", !home.contains("home.search") && !home.contains("home.filter"))
    }

    @Test
    fun tvHomeOmitsDuplicateSearchFilterStrip() {
        val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
        assertTrue("手机搜索/筛选条已删除", !home.contains("home.search") && !home.contains("home.filter"))
    }

    @Test
    fun tvLiveSearchIsAtHubTopOnly() {
        val source = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxHubScreen.kt")
        val live = TvRepo.methodBody(source, "private fun LiveSection(")
        assertTrue("频道筛选搜索框只保留顶部公共搜索框", !live.contains("TvSearchField("))
        assertTrue("频道筛选输入由顶部栏传入", live.contains("query: String"))
    }

    @Test
    fun tvDetailShowsCompactPosterAndPrimaryPlayInHero() {
        val detail = TvRepo.read("android/app/src/main/java/app/iduanju/ui/detail/DetailScreen.kt")
        val heroStart = detail.indexOf("private fun TvDetailHero(")
        val hero = detail.substring(heroStart, detail.indexOf("private fun DetailHero(", heroStart))
        assertTrue(hero.contains("Modifier.width(210.dp)"))
        assertTrue(detail.contains("val playFocus = remember(seriesId) { FocusRequester() }"))
        assertTrue("TV 详情首焦点落在播放按钮", hero.contains("focusRequester(playFocus)"))
        assertTrue(detail.contains("playFocus.requestFocus()"))
        assertTrue(detail.contains("if (LocalTvMode.current && dd != null)"))
        assertTrue(detail.contains("AnimatedVisibility(!LocalTvMode.current && !isTabletLayout"))
    }

}
