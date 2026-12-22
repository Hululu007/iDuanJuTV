package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放器遥控键契约（对照 WebHTV SpeedAdjustKeyContractTest / SeekOwnership 的拦截顺序教训）：
 * - KeyDown 门禁在最前、锁屏放行其次，然后才轮到具体键——顺序改变会造成误触或吞键；
 * - 左右 = ±10s（直播换台），上下只在控制栏隐藏时消费（显示时让焦点在控制栏内部移动）；
 * - OK 遇面板/频道抽屉/中心键抑制时不抢；菜单键开倍速面板；
 * - 媒体键（播放/暂停/下一首/上一首）必须接住。
 */
class TvPlayerKeyContractTest {

    private val body = TvRepo.methodBody(TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt"), "private fun onTvRemoteKey")

    private fun indexOf(s: String): Int = body.indexOf(s).also { assertTrue("契约缺失: $s", it >= 0) }

    @Test
    fun ordering_keyDownGateBeforeLockedBeforeKeys() {
        val keyDown = indexOf("if (e.type != KeyEventType.KeyDown) {")
        val whenStart = indexOf("when (nativeCode)")
        assertTrue("KeyDown 门禁必须最先", keyDown < whenStart)
    }

    @Test
    fun leftRight_seekTenSeconds_liveSwitchChannel() {
        assertTrue(indexOf("session.seekBy(-10_000L)") < indexOf("session.seekBy(10_000L)"))
        indexOf("if (session.hasPrev) session.prev()")
        indexOf("if (session.hasNext) session.next()")
        assertTrue("方向键处理后必须显示控制栏", body.contains("ui.showChrome = true"))
    }

    @Test
    fun liveHiddenChrome_usesFongMiDirectionMap() {
        assertTrue(body.contains("KEYCODE_DPAD_UP -> { if (session.hasPrev) session.prev(); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_DOWN -> { if (session.hasNext) session.next(); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_LEFT -> { session.switchSource(-1); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_RIGHT -> { session.switchSource(1); return true }"))
        // 控制条显示时直播也必须放行方向键（否则除首焦「线路」外 chip 全不可达）；换台/切线路只在隐藏时拦截。
        assertTrue(body.contains("if (tvChildOwnsFocus && nativeCode in TV_DPAD_KEYS) return false"))
        assertTrue("直播不得再拦截已显示控制条的方向键", !body.contains("(!session.live || ui.panel != null)"))
        val session = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")
        assertTrue(session.contains("fun switchSource(direction: Int = 1)"))
        assertTrue(session.contains("(lineIndex + direction).mod(lines.size)"))
    }

    @Test
    fun liveKeyDirections_areUpDownChannelsLeftRightSources() {
        assertTrue(body.contains("KEYCODE_DPAD_UP -> { if (session.hasPrev) session.prev(); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_DOWN -> { if (session.hasNext) session.next(); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_LEFT -> { session.switchSource(-1); return true }"))
        assertTrue(body.contains("KEYCODE_DPAD_RIGHT -> { session.switchSource(1); return true }"))
    }

    @Test
    fun upDown_vodOnlyRevealHiddenChrome() {
        indexOf("if (!ui.showChrome) { ui.showChrome = true; return true }")
    }

    @Test
    fun ok_playPause_withPanelPassthrough() {
        val panel = indexOf("ui.panel != null -> return false")
        val toggle = body.indexOf("session.togglePlay()")
        assertTrue("面板打开时 OK 必须让给面板，不能直接播放", panel >= 0 && toggle > panel)
    }

    @Test
    fun liveHiddenOk_threeStageFavoriteAndChannels() {
        val src = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt")
        assertTrue("直播隐藏控制栏时必须先武装 OK KeyDown", body.contains("if (session.live && !ui.showChrome && ui.panel == null && nativeCode in TV_OK_KEYS)"))
        assertTrue("长按必须使用 Android KeyEvent repeatCount", body.contains("androidEvent.repeatCount > 0"))
        assertTrue("长按动作必须指向收藏回调", body.contains("ui.tvOkFavorite?.invoke()"))
        assertTrue("短按必须在 KeyUp 打开频道列表", body.contains("ui.tvOkOpenChannels?.invoke()"))
        assertTrue("播放器必须绑定直播收藏动作", src.contains("idj.toggleFavorite(session.episode!!.title)"))
        assertTrue("播放器必须绑定打开频道面板动作", src.contains("ui.panel = PlayerPanel.Channels"))
        assertTrue("必须保留独立 OK 键位集合", src.contains("private val TV_OK_KEYS = setOf("))
    }

    @Test
    fun menu_opensFongMiControlBar_forAllPlaybackModes() {
        indexOf("AndroidKeyEvent.KEYCODE_MENU ->")
        val start = body.indexOf("AndroidKeyEvent.KEYCODE_MENU ->")
        val branch = body.substring(start, body.indexOf("return true", start))
        assertTrue("MENU 必须呼出控制栏", branch.contains("ui.showChrome = true"))
        assertTrue("MENU 必须关闭当前面板", branch.contains("ui.panel = null"))
        assertTrue("MENU 必须关闭当前面板", branch.contains("ui.panel = null"))
        assertTrue("MENU 必须打焦点脉冲", branch.contains("ui.tvMenuPulse++"))
        assertTrue("控制栏行为不按直播/点播分支", !branch.contains("if (session.live)"))
        assertTrue("方向键菜单不应继续压成手机式 10 秒处理", !branch.contains("PlayerPanel.Speed"))
    }

    @Test
    fun menuPulse_targetsFirstVisibleControl_andTvHasNoLockButton() {
        val src = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt")
        // 第 4 批：MENU 脉冲改为「等控制项挂载再请求」，目标仍是 menuControlFocus。
        assertTrue("MENU 脉冲请求控制项焦点", src.contains("landing.await(\"player:menu\", menuControlFocus"))
        assertTrue("MENU 焦点只在 TV 播放栏生效", src.contains("tvMenuFocus = if (isTv) menuControlFocus else null"))
        val stage = TvRepo.methodBody(src, "private fun PlayerStage(")
        assertTrue("锁屏残留必须删除", !stage.contains("ui.locked"))
    }

    @Test
    fun visibleChromeGivesAllDpadAndOkEventsToFocusedControls() {
        indexOf("val tvChildOwnsFocus = ui.showChrome || ui.panel != null")
        indexOf("if (tvChildOwnsFocus && nativeCode in TV_DPAD_KEYS) return false")
        assertTrue(TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt").contains("private val TV_DPAD_KEYS = setOf"))
    }

    @Test
    fun tvPlayerSkipsBackdropCapture() {
        val src = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerScreen.kt")
        assertTrue(src.contains("val backdrop: Backdrop? = if (controls && !isTv) layer else null"))
        assertTrue(src.contains("if (controls && !isTv) Modifier.layerBackdrop(layer) else Modifier"))
    }

    @Test
    fun mediaKeys_handled() {
        indexOf("KEYCODE_MEDIA_PLAY_PAUSE")
        indexOf("KEYCODE_MEDIA_NEXT ->")
        indexOf("KEYCODE_MEDIA_PREVIOUS ->")
        assertTrue("媒体切集必须排除直播", body.contains("if (!session.live) session.next()") && body.contains("if (!session.live) session.prev()"))
    }
}
