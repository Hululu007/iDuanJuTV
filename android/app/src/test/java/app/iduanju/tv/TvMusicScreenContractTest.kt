package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 音乐页焦点契约：
 * - 所有可聚焦节点必须走全工程唯一的一套 [tvFocusHighlight] + [tvRemoteClick]（不自造焦点环、不自造确认键）；
 * - 方向规则必须写在 focusable 之前，否则规则会挂到高亮节点而不是真正的焦点目标；
 * - 请求器不能复用：同一 FocusRequester 绑两个节点会导致焦点目标不确定（WebDAV 页面踩过的坑）；
 * - 音乐对象必须惰性，进入页面之前不得创建 ExoPlayer（启动性能约束）。
 */
class TvMusicScreenContractTest {

    private val path = "android/app/src/main/java/app/iduanju/ui/music/MusicTvScreen.kt"
    private val screen = TvRepo.read(path)

    @Test
    fun focusRingAndConfirmComeFromSharedComponents() {
        assertTrue("必须使用共享焦点环", screen.contains(".tvFocusHighlight("))
        assertTrue("必须使用共享遥控确认（含 280ms 防抖）", screen.contains(".tvRemoteClick("))
        assertTrue("不得自造焦点环", !screen.contains("drawRoundRect(") && !screen.contains("onFocusChanged"))
        assertTrue("不得自造确认键拦截（键位判断只能出现在榜单行左右切换）", Regex("KEYCODE_DPAD_CENTER").findAll(screen).count() == 1)
    }

    @Test
    fun directionRulesPrecedeFocusable() {
        // 榜单行是唯一的自建焦点节点：focusProperties → tvFocusHighlight → onPreviewKeyEvent → focusable 顺序固定。
        val start = screen.indexOf(".focusRequester(chartRowFocus)")
        val end = screen.indexOf(".focusable()", start)
        assertTrue("榜单行必须显式绑定请求器", start >= 0 && end > start)
        val chain = screen.substring(start, end)
        assertTrue("方向规则必须在 focusable 之前", chain.indexOf(".focusProperties {") in 0 until chain.indexOf(".tvFocusHighlight("))
        assertTrue("焦点环必须在 focusable 之前", chain.indexOf(".tvFocusHighlight(") < chain.indexOf(".onPreviewKeyEvent"))
    }

    @Test
    fun everyFocusRequesterIsDistinct() {
        val declared = Regex("""val (\w+)(?:Focus)? = remember \{ FocusRequester\(\) \}""").findAll(screen).map { it.groupValues[1] }.toList()
        assertTrue("必须声明多个独立请求器", declared.size >= 7)
        // 每个节点只能绑一个请求器；同名请求器出现在两处 .focusRequester() 就是复用。
        for (name in declared) {
            val uses = Regex("""\.focusRequester\($name\)""").findAll(screen).count()
            assertTrue("请求器 $name 被绑定到 $uses 个节点（只允许 1 个）", uses <= 1)
        }
    }

    @Test
    fun initialFocusLandsOnFirstTab() {
        assertTrue("进入页面焦点必须落到第一个页签", screen.contains("tabFocus[0].requestFocus()"))
        assertTrue("重试机制必须存在（首帧布局未完成时 requestFocus 会抛异常）", screen.contains("repeat(6)"))
        assertTrue("必须捕获请求失败", screen.contains("runCatching { tabFocus[0].requestFocus() }"))
    }

    @Test
    fun backKeyReturnsHomeInsteadOfExiting() {
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        assertTrue("音乐页返回必须回首页", root.contains("if (nav.currentBackStackEntry?.destination?.route == \"music\") goHome()"))
    }

    @Test
    fun musicObjectsStayLazy() {
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        assertTrue("musicStore 必须惰性", Regex("""val musicStore: [\w.]+ by lazy""").containsMatchIn(app))
        assertTrue("musicPlayer 必须惰性", Regex("""val musicPlayer: [\w.]+ by lazy""").containsMatchIn(app))
        assertTrue("页面内只在进入时 remember 一次", screen.contains("val player = remember { ia.musicPlayer }"))
    }

    @Test
    fun listImagesUseAdaptivePosterImage() {
        assertTrue("封面必须走设备档位采样入口", screen.contains("AdaptivePosterImage("))
        assertTrue("不得直接用 AsyncImage 绕开采样策略", !screen.contains("AsyncImage("))
    }
}
