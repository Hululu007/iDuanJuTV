package app.iduanju.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 炭灰橙光主题（TV 深色优先）+ 白边修复 + 极简黑金图标契约。 */
class TvCharcoalOrangeThemeContractTest {
    private val theme = TvRepo.read("android/app/src/main/java/app/iduanju/ui/theme/Theme.kt")
    private val designKit = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")
    private val glassControls = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassControls.kt")
    private val overlays = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassOverlays.kt")
    private val tvSupport = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvSupport.kt")
    private val musicTheme = TvRepo.read("android/app/src/main/java/app/iduanju/music/YimengMusicTheme.kt")
    private val colors = TvRepo.read("android/app/src/main/res/values/colors.xml")
    private val mainActivity = TvRepo.read("android/app/src/main/java/app/iduanju/MainActivity.kt")

    @Test fun charcoalOrangeTokens() {
        // 深色（TV 主形态）：炭灰近黑底 + 暖橙 + 金橙；浅色：暖纸白 + 深橙。
        assertTrue(theme.contains("炭灰橙光"))
        assertTrue(theme.contains("bg = Color(0xFF141414)"))
        assertTrue(theme.contains("accent = Color(0xFFFF7A1A)"))
        assertTrue(theme.contains("accentWarm = Color(0xFFFFB03A)"))
        assertTrue(theme.contains("bg = Color(0xFFFAF6EF)"))
        assertTrue(theme.contains("accent = Color(0xFFB84A08)"))
        // 旧蓝灰 / 暖阳国风不得残留。
        assertFalse(theme.contains("0xFF8AB4FF"))
        assertFalse(theme.contains("0xFF286DEF"))
        assertFalse(theme.contains("暖阳国风"))
        assertFalse(theme.contains("0xFFF5EEDD"))
        assertFalse(theme.contains("0xFF171310"))
        // TV 深色优先恒炭灰底 + 大字。
        assertTrue(mainActivity.contains("IdjTheme(dark = tv || isSystemInDarkTheme())"))
        assertTrue(tvSupport.contains("const val TV_FONT_SCALE = 1.12f"))
        // 播放按钮渐变同步暖橙 / 金橙，不留朱红 / 蓝。
        assertTrue(designKit.contains("listOf(Color(0xFFFF7A1A), Color(0xFFFFB03A))"))
        assertFalse(musicTheme.contains("0xFFC8F542"))
    }

    @Test fun focusRingHasNoPureWhite() {
        // 三层焦点环：外暖橙 / 中金橙 / 内深炭半透明，统一走 focus* token。
        assertTrue(theme.contains("focusOuter = Color(0xFFFF7A1A)"))
        assertTrue(theme.contains("focusMid = Color(0xFFFFB03A)"))
        assertTrue(theme.contains("focusInner = Color(0xD1141414)"))
        assertTrue(tvSupport.contains("val accentRing = c.focusOuter"))
        assertTrue(tvSupport.contains("val midRing = c.focusMid"))
        assertTrue(tvSupport.contains("val innerRing = c.focusInner"))
        assertFalse(tvSupport.contains("if (c.dark) Color.White else c.bg"))
    }

    @Test fun whiteEdgeFixes() {
        // 弹层去旧蓝灰 / 冷近白，走 elevated/sheet + cardBorder token。
        assertFalse(overlays.contains("0xFF202329"))
        assertFalse(overlays.contains("0xFFF4F5F7"))
        assertTrue(overlays.contains("if (c.dark) c.elevated else c.sheet"))
        // 分段滑块去纯白走 thumb token；onMedia 压视频白边保留。
        assertTrue(designKit.contains(".background(c.thumb)"))
        assertTrue(glassControls.contains("if (onMedia) Color.White.copy(0.17f) else c.thumb"))
        // 音乐白描边清零，边框走 cardBorder token。
        assertFalse(musicTheme.contains("Color.White"))
        assertTrue(musicTheme.contains("IdjThemeColors.cardBorder"))
        // 启动图 / 扫码页旧蓝残留清零，炭灰底与主题同值。
        val tvStart = TvRepo.read("android/app/src/main/res/drawable/tv_start.xml")
        assertTrue(tvStart.contains("#141414"))
        assertFalse(tvStart.contains("#111317"))
        for (qr in listOf(
            "android/app/src/main/java/app/iduanju/tvbox/QrImport.kt",
            "android/app/src/main/java/app/iduanju/tvbox/QrInputServer.kt",
            "android/app/src/main/java/app/iduanju/ui/search/QrSearch.kt",
        )) {
            val page = TvRepo.read(qr)
            assertTrue(page.contains("#141414"))
            assertTrue(page.contains("#ff7a1a"))
            assertFalse(page.contains("#8ab4ff"))
            assertFalse(page.contains("#111317"))
        }
    }

    @Test fun startupGateDoesNotWaitContentFilter() {
        // 冷启动提速：contentFilter 惰性构造，不占 Ready 门禁并发池；首帧后只等 6 帧启动预热。
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        assertTrue(app.contains("val contentFilter: app.iduanju.data.ContentFilterStore by lazy"))
        assertFalse(app.contains("stage(\"content-filter\")"))
        assertTrue(root.contains("val frames = 6"))
    }

    @Test fun liquidGlassThemeCoexistsAndSwitches() {
        val theme = TvRepo.read("android/app/src/main/java/app/iduanju/ui/theme/Theme.kt")
        assertTrue(theme.contains("LiquidGlass(\"liquid_glass\""))
        assertTrue(theme.contains("focusOuter = Color(0xFF38BDF8)"))
        val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")
        assertTrue(profile.contains("updateThemeStyle(style)"))
        val settings = TvRepo.read("android/app/src/main/java/app/iduanju/data/SettingsStore.kt")
        assertTrue(settings.contains("ui.themeStyle"))
    }

    @Test fun blackGoldIconBackground() {
        // 极简黑金图标：adaptive 背景哑光黑保留，旧粉底不得残留；炭灰橙光品牌色登记在册。
        assertTrue(colors.contains("#111111"))
        assertFalse(colors.contains("#F95273"))
        assertTrue(colors.contains("#141414"))
        assertTrue(colors.contains("#FF7A1A"))
    }
}
