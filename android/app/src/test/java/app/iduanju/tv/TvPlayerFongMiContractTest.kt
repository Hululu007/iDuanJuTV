package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 播放器 WebHTV 风格契约：
 * - TV 专属，手机 / 平板保持 PlayerChrome 原布局；
 * - 顶栏 = 返回 · 标题 · 分辨率；操作统一位于底部横向遥控菜单；
 * - 中央后退 10 / 播放暂停 / 前进 10 在点播与直播都显示；
 * - 底部一行纯文字操作项，无图标、无玻璃卡片；进度条右侧显示总时长；
 * - OK：控制栏隐藏时只负责呼出控制栏（不再直接暂停），MENU 呼出并落焦首项。
 */
class TvPlayerFongMiContractTest {
    private val screen = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt")
    private val tv = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerTv.kt")
    private val chrome = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerChrome.kt")
    private val timeline = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerTimeline.kt")

    @Test
    fun tvConsoleReplacesIconChips_tvOnly() {
        // 手机/平板仍走 PlayerChrome 原布局；TV 提前返回。
        assertTrue(chrome.contains("if (LocalTvMode.current) {"))
        assertTrue(chrome.contains("TvConsole(session, ui, dims, enabled, seekPreview, alpha, tvMenuFocus, modifier)"))
        // 纯文字 chip：没有 icon 参数，文字项直接映射现有面板。
        assertTrue(tv.contains("internal fun TvTextChip("))
        assertTrue(tv.contains("TvTextChip(\"下一集\""))
        assertTrue(tv.contains("TvTextChip(\"选集\""))
        assertTrue(tv.contains("TvTextChip(\"播放器\""))
        assertTrue(tv.contains("Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())"))
        assertTrue("操作条必须位于进度条之前", tv.indexOf("TvVodRow(session") < tv.indexOf("PlayerTimeBar(session.clock"))
    }

    @Test
    fun topBarTitleWithResolution_withoutPhoneStyleSideRail() {
        assertTrue(screen.contains("if (isTv) TvTopBar(session, dims, label, chromeOn, alpha, onBack)"))
        assertTrue(tv.contains("session.tags.res"))
        assertTrue(!screen.contains("if (isTv && !ui.locked) TvSideRail("))
    }

    @Test
    fun centerTransportOnlyForLiveOnTv() {
        // TV 完全不渲染手机式中央 −10s / 播放 / +10s 圆钮组（换台/暂停走底部 TV 控制区）。
        val at = screen.indexOf("// TV：中央手机式 ±10s 圆形按钮组不渲染")
        assertTrue(at >= 0 && screen.indexOf("CenterTransport(session", at).let { it > at && it - at < 400 })
        assertTrue(!screen.contains("if (session.live || isTv) {"))
        assertTrue(screen.contains("if (session.live && !isTv) {"))
    }

    @Test
    fun timelineShowsTotalOnTv() {
        assertTrue(timeline.contains("total: Boolean = false"))
        assertTrue(timeline.contains("if (total) TotalText(style, clock) else RemainingText(style, clock)"))
    }

    @Test
    fun okKeyRevealsChrome_menuDropsFocusOnFirstControl() {
        val body = TvRepo.methodBody(screen, "private fun onTvRemoteKey")
        assertTrue(body.contains("!ui.showChrome -> { ui.showChrome = true; ui.tvMenuPulse++; return true }"))
        assertTrue(screen.contains("menuControlFocus.requestFocus()"))
    }

    @Test
    fun tvHasNoLockControl_phoneKeepsIt() {
        // 纯 TV：锁屏是手机交互，TV 侧栏与播放层都不再提供锁屏入口。
        assertTrue(!tv.contains("TvLockedBadge"))
        assertTrue(!tv.contains("\"锁定\""))
        assertTrue(!screen.contains("TvLockedBadge("))
        assertTrue("手机/平板锁屏按钮保留", screen.contains("if (!LocalTvMode.current && (dims.wide || ui.locked)"))
        assertTrue(screen.contains("if (nativeCode == AndroidKeyEvent.KEYCODE_MENU) {"))
    }

    @Test
    fun webHtvMenuUsesRealActionsOnly() {
        val vod = TvRepo.methodBody(tv, "private fun RowScope.TvVodRow")
        val live = TvRepo.methodBody(tv, "private fun RowScope.TvLiveRow")
        assertTrue(vod.indexOf("TvTextChip(\"下一集\"") < vod.indexOf("TvTextChip(\"上一集\""))
        assertTrue(vod.contains("session.retry()"))
        assertTrue(vod.contains("ui.toggle(PlayerPanel.Episodes)"))
        assertTrue(!vod.contains("TvTextChip(\"硬解\""))
        assertTrue(!vod.contains("TvTextChip(\"循环\""))
        assertTrue(!live.contains("TvTextChip(\"反转\""))
        assertTrue(!live.contains("TvTextChip(\"跨类\""))
    }

    @Test
    fun tvChromeDoesNotAutoHide_andBackClosesUiFirst() {
        val body = TvRepo.methodBody(screen, "private fun onTvRemoteKey")
        // WebHTV 行为：TV 不用手机式 4 秒自动收起；返回键先收控制栏再退出播放。
        assertTrue(screen.contains("val tvChromeHeld = isTv"))
        assertTrue(body.contains("ui.showChrome -> { ui.showChrome = false"))
    }
}
