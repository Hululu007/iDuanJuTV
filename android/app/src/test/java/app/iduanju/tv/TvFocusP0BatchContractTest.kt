package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 焦点 P0 八项 + 直播排版残留契约：
 *
 * 1. 直播控制条显示时方向键放行给 chip，换台 / 切线路只在隐藏时拦截；
 *    DockSpace 24dp、控制条 chip 黑 28% 底衬 / 环圆角一致 / 高 44dp、直播列表横向 padding。
 * 2. 弹幕不透明度 / 字号滑杆 TV 可聚焦、左右键步进。
 * 3. 详情横屏双栏播放按钮挂 playFocus、选集传 episodeFocus。
 * 4. Board 初始落点到内容首项（返回键 TV 不渲染、请求器被丢弃）。
 * 5. 设置子页落点三连：SettingsPage 透传 key、插件行登记 mount、片源 / 插件 / 内容过滤首项落点。
 * 6. TVBoxHub 初始落点到内容首项（配置按钮兜底）。
 * 7. landing 判 requestFocus() 返回值，不假报成功。
 * 8. 输入弹窗初始焦点落输入框（不在 actions 里，必须传登记的 mount key）。
 */
class TvFocusP0BatchContractTest {

    private fun read(path: String) = TvRepo.read("android/app/src/main/java/app/iduanju/$path")

    private val playerScreen = read("ui/player/PlayerScreen.kt")
    private val playerTv = read("ui/player/PlayerTv.kt")
    private val playerLive = read("ui/player/PlayerLive.kt")
    private val danmaku = read("ui/player/DanmakuOverlay.kt")
    private val detail = read("ui/detail/DetailScreen.kt")
    private val board = read("ui/category/BoardScreen.kt")
    private val kit = read("ui/profile/SettingsKit.kt")
    private val sources = read("ui/profile/SourcesScreen.kt")
    private val plugins = read("ui/profile/PluginsScreen.kt")
    private val filter = read("ui/profile/ContentFilterScreen.kt")
    private val hub = read("tvbox/TVBoxHubScreen.kt")
    private val landing = read("ui/components/TvFocusLanding.kt")
    private val overlays = read("ui/components/GlassOverlays.kt")

    @Test
    fun liveChromeShown_dpadGoesToChips_hiddenIntercepts() {
        assertTrue("控制条显示/面板打开时方向键放行（直播不例外）",
            playerScreen.contains("if (tvChildOwnsFocus && nativeCode in TV_DPAD_KEYS) return false"))
        assertTrue("不得回退到直播拦截已显示控制条",
            !playerScreen.contains("(!session.live || ui.panel != null)"))
        assertTrue("隐藏时上下换台仍在", playerScreen.contains("KEYCODE_DPAD_UP -> { if (session.hasPrev) session.prev(); return true }"))
        assertTrue("隐藏时左右切线路仍在", playerScreen.contains("KEYCODE_DPAD_LEFT -> { session.switchSource(-1); return true }"))
        assertTrue("首焦 chip 登记 player:menu mount，MENU 落点才等得到",
            playerTv.contains("Modifier.tvFocusMount(\"player:menu\", focus).focusRequester(focus)"))
    }

    @Test
    fun liveLayout_dockSpaceChipAndListPadding() {
        assertTrue("DockSpace 112→24", hub.contains("private val DockSpace = 24.dp") && !hub.contains("DockSpace = 112.dp"))
        assertTrue("控制条 chip 高 44", playerTv.contains(".heightIn(min = 44.dp)"))
        assertTrue("控制条 chip 黑 28% 底衬", playerTv.contains(".background(Color.Black.copy(alpha = 0.28f))"))
        assertTrue("chip 圆角与焦点环一致（14dp）", playerTv.contains(".clip(RoundedCornerShape(14.dp))"))
        assertTrue("TVBox 直播列表横向 padding，环不贴边",
            hub.contains("contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = DockSpace)"))
        assertTrue("播放器频道列表横向 padding，环不贴边",
            playerLive.contains("contentPadding = PaddingValues(horizontal = 6.dp)"))
    }

    @Test
    fun danmakuSliders_tvFocusableLeftRightSteps() {
        val body = TvRepo.methodBody(danmaku, "private fun DanmakuContinuousSlider(")
        assertTrue("滑杆 TV 可聚焦", body.contains("Modifier.tvFocusHighlight(radius = 14.dp).focusable()"))
        assertTrue("左键减小", body.contains("Key.DirectionLeft -> (currentValue - step)"))
        assertTrue("右键增大", body.contains("Key.DirectionRight -> (currentValue + step)"))
        assertTrue("上下键放行走焦点导航", body.contains("else -> return@onKeyEvent false"))
        assertTrue("不透明度滑杆带 label", danmaku.contains("label = \"不透明度\""))
        assertTrue("字号滑杆带 label", danmaku.contains("label = \"弹幕字号\""))
        assertTrue("弹幕面板首项登记 mount", danmaku.contains("tvFocusMount(\"player-panel:first\", panelFirstFocus)"))
    }

    @Test
    fun detailTwoPane_playAndEpisodeFocusWired() {
        assertTrue("双栏播放按钮挂 playFocus",
            detail.contains("Modifier.weight(1f).then(if (isTvDetail) Modifier.focusRequester(playFocus) else Modifier)"))
        assertTrue("双栏选集传 episodeFocus",
            detail.contains("episodeFocus = if (isTvDetail) episodeFocus else null"))
        assertTrue("claimed 判 requestFocus 返回值",
            detail.contains("runCatching { episodeFocus.requestFocus() }.getOrDefault(false)") &&
                !detail.contains("requestFocus() }.isSuccess"))
    }

    @Test
    fun board_landsOnFirstContentItem() {
        assertTrue("Board 等首项挂载再落点", board.contains("landing.await(\"board:first\", firstFocus)"))
        assertTrue("首项登记 mount", board.contains("Modifier.tvFocusMount(\"board:first\", firstFocus).focusRequester(firstFocus)"))
        assertTrue("只落一次、已滚动返回不白等不抢焦",
            board.contains("if (!isTv || landed || items.isEmpty() || grid.firstVisibleItemIndex > 0) return@LaunchedEffect"))
    }

    @Test
    fun settingsSubPages_initialFocusChainComplete() {
        assertTrue("SettingsPage 透传 tvInitialFocusKey",
            kit.contains("tvInitialFocusKey: String? = null") && kit.contains("tvInitialFocusKey = tvInitialFocusKey"))
        assertTrue("没传内容落点不白等返回键",
            kit.contains("if (!isTv || initialFocus == null || initialKey == null) return@LaunchedEffect"))
        assertTrue("片源首行落点成对传 key", sources.contains("tvInitialFocusKey = if (isTv) \"sources:plugins\" else null"))
        assertTrue("片源首行登记 mount", sources.contains("anchorKey = \"sources:plugins\""))
        assertTrue("内容过滤首项落点", filter.contains("tvInitialFocusKey = \"content-filter:cjk\""))
        assertTrue("内容过滤首项登记 mount", filter.contains("Modifier.tvFocusMount(anchorKey, focus)"))
        assertTrue("插件页首项 key 与 tvFirst 成对",
            plugins.contains("tvInitialFocusKey = if (isTv) tvInstalledKeys.firstOrNull() ?: tvBundledKeys.firstOrNull() ?: \"plugins:url\" else null"))
        assertTrue("已安装插件行登记 mount", plugins.contains("anchorKey = \"inst:\" + p.id"))
        assertTrue("推荐插件行登记 mount", plugins.contains("anchorKey = \"bund:\" + m.id"))
        assertTrue("SourceRow 真正登记 mount",
            plugins.contains("Modifier.tvFocusMount(anchorKey, focusRequester)"))
    }

    @Test
    fun tvboxHub_landsOnContentWithConfigFallback() {
        assertTrue("Hub 落点候选：内容首项 → 配置按钮",
            hub.contains("landing.land(listOf(\"tvbox:content\" to contentFocus, \"tvbox:config\" to configFocus), timeoutMs = 700)"))
        assertTrue("海报首格登记 mount", hub.contains("Modifier.tvFocusMount(\"tvbox:content\", firstFocus).focusRequester(firstFocus)"))
        assertTrue("直播首行登记 mount", hub.contains("Modifier.tvFocusMount(\"tvbox:content\", firstFocus).focusRequester(firstFocus)"))
        assertTrue("配置按钮兜底登记 mount", hub.contains("Modifier.tvFocusMount(\"tvbox:config\", configFocus).focusRequester(configFocus)"))
    }

    @Test
    fun landing_doesNotReportFalseSuccess() {
        assertTrue("await 判 requestFocus 返回值",
            landing.contains("runCatching { requester.requestFocus() }.getOrDefault(false)"))
        assertTrue("不得只判没抛异常", !landing.contains("requester.requestFocus() }.isSuccess"))
    }

    @Test
    fun inputDialog_initialFocusLandsOnField() {
        assertTrue("GlassAlert 支持非 action 初始焦点 key", overlays.contains("initialFocusKey: String? = null"))
        assertTrue("DialogActions 用调用方 mount key 等待",
            overlays.contains("val key = initialFocusKey ?: \"dialog:action:\$actionIndex\""))
        assertTrue("输入框登记 mount", plugins.contains("Modifier.tvFocusMount(\"dialog:input\", inputFocus)"))
        assertTrue("输入弹窗传 mount key", plugins.contains("initialFocusKey = if (isTv && initialText.isBlank()) \"dialog:input\" else null"))
        assertTrue("采集站名称框登记 mount 并传 key",
            plugins.contains("tvFocusMount(\"dialog:cms-name\", nameRequester)") &&
                plugins.contains("initialFocusKey = if (isTv) \"dialog:cms-name\" else null"))
    }
}
