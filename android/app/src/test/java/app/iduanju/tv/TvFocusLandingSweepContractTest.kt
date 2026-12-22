package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 第 4 批契约：TV 版「进入页面 / 打开面板 / 打开弹窗」不再用固定延时盲请求焦点。
 *
 * 允许保留固定延时的只有两类，且都不在本契约管辖内：
 * 1. 业务轮询（网盘登录态、订阅刷新）；
 * 2. 控制栏 4 秒自动隐藏、Toast 停留等时间语义。
 */
class TvFocusLandingSweepContractTest {

    private fun read(path: String) = TvRepo.read("android/app/src/main/java/app/iduanju/$path")

    private val profile = read("ui/profile/ProfileScreen.kt")
    private val kit = read("ui/profile/SettingsKit.kt")
    private val verify = read("ui/components/SiteVerifyHost.kt")
    private val login = read("ui/profile/PluginLoginDialog.kt")
    private val overlays = read("ui/components/GlassOverlays.kt")
    private val music = read("ui/music/MusicTvScreen.kt")
    private val screen = read("ui/player/PlayerScreen.kt")
    private val panels = read("ui/player/PlayerPanels.kt")
    private val live = read("ui/player/PlayerLive.kt")
    private val chrome = read("ui/player/PlayerChrome.kt")
    private val search = read("ui/search/SearchScreen.kt")
    private val library = read("ui/library/LibraryListScreen.kt")
    private val actor = read("ui/profile/ActorProfileScreen.kt")
    private val plugins = read("ui/profile/PluginsScreen.kt")
    private val board = read("ui/category/BoardScreen.kt")
    private val hub = read("tvbox/TVBoxHubScreen.kt")

    @Test
    fun profile_landsOnPluginRowByMountWait() {
        assertTrue("我的：插件行落点走 landing", profile.contains("landing.land(listOf(\"profile:plugins\" to tvFirstFocus))"))
        assertTrue("我的：插件行登记挂载 key", profile.contains("anchorKey = \"profile:plugins\""))
        assertTrue("我的：不再盲重试 8 次", !profile.contains("repeat(8) {"))
    }

    @Test
    fun subPage_and_dialogs_useMountWait() {
        assertTrue("子页：等初始焦点挂载", kit.contains("landing.await(initialKey, initialFocus)"))
        assertTrue("子页：没传内容落点时不得白等返回键（TV 不渲染返回三角）",
            kit.contains("if (!isTv || initialFocus == null || initialKey == null) return@LaunchedEffect"))
        assertTrue("站点验证：等「完成」挂载", verify.contains("landing.await(\"site-verify:done\", doneFocus)"))
        assertTrue("插件登录：等「关闭」挂载", login.contains("landing.await(\"plugin-login:close\", closeFocus)"))
        assertTrue("弹窗动作：等目标按钮挂载", overlays.contains("landing.await(key, target, timeoutMs = 800)"))
    }

    @Test
    fun musicPage_landsOnTabAndListByMountWait() {
        assertTrue("音乐：首个页签落点", music.contains("landing.await(\"music:tab0\", tabFocus[0])"))
        assertTrue("音乐：列表首行落点", music.contains("landing.await(\"music:list\", listFocus, timeoutMs = 600)"))
        assertTrue("音乐：设置弹窗「关闭」落点", music.contains("landing.await(\"music-settings:close\", closeFocus)"))
    }

    @Test
    fun player_rootMenuAndPanel_useMountWait() {
        assertTrue("播放器：根节点落点", screen.contains("landing.await(\"player:root\", rootFocus, timeoutMs = 800)"))
        assertTrue("播放器：MENU 脉冲落点", screen.contains("landing.await(\"player:menu\", menuControlFocus, timeoutMs = 600)"))
        assertTrue("播放器：面板首项落点", panels.contains("landing.await(\"player-panel:first\", panelFirstFocus, timeoutMs = 800)"))
        assertTrue("播放器：频道面板当前行落点", panels.contains("landing.await(\"player-panel:channels\", channelsFirstFocus, timeoutMs = 800)"))
        assertTrue("播放器：频道当前行登记挂载 key", live.contains("tvFocusMount(\"player-panel:channels\", LocalChannelsFirstFocus.current)"))
        assertTrue("播放器：控制项登记挂载 key", chrome.contains("tvFocusMount(\"player:menu\", tvMenuFocus)"))
    }

    @Test
    fun searchInput_waitsForMount_andTvSkipsSoftKeyboard() {
        assertTrue("搜索框落点等挂载", search.contains("landing.await(\"search:input\", focusRequester, timeoutMs = 800)"))
        assertTrue("搜索框登记挂载 key", search.contains("tvFocusMount(\"search:input\", focusRequester)"))
        assertTrue("电视不弹软键盘", search.contains("if (ok && !tvSearch) runCatching { keyboard?.show() }"))
        assertTrue("搜索不得恢复 delay(80) 盲请求", !search.contains("delay(80)"))
    }

    @Test
    fun libraryActorCmsDialog_landAndMarginsCloseOut() {
        assertTrue("收藏/历史：首项落点走 landing", library.contains("landing.await(\"library:\$kind:first\", firstFocus)"))
        assertTrue("收藏/历史：首项登记挂载 key", library.contains("tvFocusMount(\"library:\$kind:first\", firstFocus)"))
        assertTrue("演员页：作品首项落点走 landing", actor.contains("landing.await(\"actor:first\", firstFocus)"))
        assertTrue("演员页：作品首项登记挂载 key", actor.contains("tvFocusMount(\"actor:first\", firstFocus)"))
        assertTrue("CMS弹窗：confirmFocus 真挂添加动作", plugins.contains("confirmFocusRequester = if (isTv) confirmFocus else null"))
        assertTrue("CMS弹窗：成人站勾选在焦点链上", plugins.contains("down = cancelFocus"))
        assertTrue("Board边距收口 pagePadding", board.contains("start = metrics.pagePadding, end = metrics.pagePadding"))
        assertTrue("Hub边距收口 rootStart/pagePadding", hub.contains("start = hubMetrics.rootStartPadding, end = hubMetrics.pagePadding") &&
            hub.contains("start = metrics.rootStartPadding, end = metrics.pagePadding"))
    }

    @Test
    fun noBlindFocusRetryLeft_inUi() {
        // 逐文件钉住：这些位置曾经是 repeat + delay 的盲请求，回退即失败。
        assertTrue("播放器不得恢复 delay(120) 盲请求", !screen.contains("delay(120)"))
        assertTrue("面板不得恢复 delay(180) 盲请求", !panels.contains("delay(180)"))
        assertTrue("弹窗动作不得恢复 delay(120) 盲请求", !overlays.contains("delay(120); runCatching"))
        assertTrue("子页不得恢复固定延时盲请求", !kit.contains("delay(160); runCatching"))
    }
}
