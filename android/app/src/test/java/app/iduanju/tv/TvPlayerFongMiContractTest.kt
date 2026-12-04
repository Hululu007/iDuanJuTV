package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 播放器 FongMi 风格契约（1.6.54）：
 * - TV 专属，手机 / 平板保持 PlayerChrome 原布局；
 * - 顶栏 = 返回 · 标题 · 分辨率；右侧竖排圆形图标（信息 / 锁 / 弹幕 / 收藏）；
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
        assertTrue(tv.contains("TvTextChip(if (session.queued) \"章节\" else \"选集\""))
        assertTrue(tv.contains("TvTextChip(\"更多设置\""))
    }

    @Test
    fun topBarTitleWithResolution_sideRailIcons() {
        assertTrue(screen.contains("if (isTv) TvTopBar(session, dims, label, chromeOn, alpha, onBack)"))
        assertTrue(tv.contains("session.tags.res"))
        assertTrue(screen.contains("if (isTv && !ui.locked) TvSideRail("))
        assertTrue(tv.contains("Icons.Filled.Info"))
        assertTrue(tv.contains("if (ui.locked) Icons.Filled.Lock else Icons.Filled.LockOpen"))
    }

    @Test
    fun centerTransportShownForVodOnTv() {
        assertTrue(screen.contains("if (session.live || isTv) {"))
        assertTrue(screen.contains("CenterTransport(session, dims, ui.showChrome && (ready || isTv)"))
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
    fun lockHasDedicatedUnlockTarget_onTv() {
        assertTrue(screen.contains("if (isTv && ui.locked) TvLockedBadge(ui, unlockFocus"))
        assertTrue(screen.contains("unlockFocus.requestFocus()"))
        assertTrue(screen.contains("if (nativeCode == AndroidKeyEvent.KEYCODE_MENU) {"))
    }
}
