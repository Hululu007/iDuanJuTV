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
        val keyDown = indexOf("if (e.type != KeyEventType.KeyDown) return false")
        val locked = indexOf("if (ui.locked) return false")
        val whenStart = indexOf("when ((e.nativeKeyEvent as AndroidKeyEvent).keyCode)")
        assertTrue("KeyDown 门禁必须最先", keyDown < locked && locked < whenStart)
    }

    @Test
    fun leftRight_seekTenSeconds_liveSwitchChannel() {
        assertTrue(indexOf("session.seekBy(-10_000L)") < indexOf("session.seekBy(10_000L)"))
        indexOf("if (session.hasPrev) session.prev()")
        indexOf("if (session.hasNext) session.next()")
        assertTrue("方向键处理后必须显示控制栏", body.contains("ui.showChrome = true"))
    }

    @Test
    fun upDown_onlyConsumeWhenChromeHidden() {
        indexOf("if (!ui.showChrome) { ui.showChrome = true; return true }")
    }

    @Test
    fun ok_playPause_withPanelPassthrough() {
        val panel = indexOf("ui.panel != null -> return false")
        val drawer = indexOf("ui.channelDrawer -> { ui.channelDrawer = false; return true }")
        val toggle = body.indexOf("session.togglePlay()")
        assertTrue("面板打开时 OK 必须让给面板，不能直接播放", panel >= 0 && toggle > panel && drawer > panel)
    }

    @Test
    fun menu_opensSpeedPanel() {
        indexOf("KeyEvent.KEYCODE_MENU ->")
        indexOf("PlayerPanel.Speed")
    }

    @Test
    fun mediaKeys_handled() {
        indexOf("KEYCODE_MEDIA_PLAY_PAUSE")
        indexOf("KEYCODE_MEDIA_NEXT ->")
        indexOf("KEYCODE_MEDIA_PREVIOUS ->")
        assertTrue("媒体切集必须排除直播", body.contains("if (!session.live) session.next()") && body.contains("if (!session.live) session.prev()"))
    }
}
