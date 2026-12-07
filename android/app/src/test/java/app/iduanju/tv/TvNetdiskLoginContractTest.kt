package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网盘登录 + 启动窗口契约：
 * - 网盘分享页必须先弹可见扫码窗口，登录 Cookie 落盘后复用；
 * - WebView 创建失败只能转成可读错误，不能让电视盒子进程退出；
 * - 电视系统启动窗口直接用品牌底图，冷启动不再是黑屏。
 */
class TvNetdiskLoginContractTest {
    private val auth = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/NetdiskAuth.kt")
    private val sniffer = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/runtime/WebSniffer.kt")
    private val verify = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/SiteVerifyHost.kt")
    private val tvTheme = TvRepo.read("android/app/src/main/res/values-television/themes.xml")
    private val tvThemeV31 = TvRepo.read("android/app/src/main/res/values-television-v31/themes.xml")

    @Test
    fun netdiskHostsAreRecognised() {
        listOf("pan.quark.cn", "pan.baidu.com", "115.com", "123pan.com", "alipan.com", "cloud.189.cn")
            .forEach { assertTrue("缺少网盘域名 $it", auth.contains(it)) }
        assertTrue(auth.contains("fun hasSession(url: String): Boolean"))
        assertTrue("Cookie 必须落盘复用", auth.contains("cm.flush()"))
    }

    @Test
    fun snifferGatesNetdiskBeforeHiddenWebView() {
        assertTrue(sniffer.contains("NetdiskAuth.isNetdisk(r.url) && !NetdiskAuth.hasSession(r.url)"))
        assertTrue(sniffer.contains("autoOnNetdiskLogin = true"))
        assertTrue("WebView 创建必须兜底", sniffer.contains("runCatching { WebView(ctx) }"))
        assertTrue("失败要转成可读错误", sniffer.contains("此设备没有可用的网页组件"))
        // 没有 WebView 的设备不许创建 WebView（那是盒子退出的来源）。
        assertTrue(sniffer.contains("SiteVerifyHost.webViewAvailable(ctx)"))
        assertTrue("渲染进程回收后要摘掉视图", sniffer.contains("view.webViewClient = WebViewClient()"))
    }

    @Test
    fun verifyDialogAutoFinishesAndGuardsWebView() {
        assertTrue(verify.contains("autoOnNetdiskLogin"))
        assertTrue("扫码确认后自动完成", verify.contains("NetdiskAuth.hasSession(req.url)"))
        assertTrue("WebView 创建兜底", verify.contains("runCatching { createPage(appCtx) }"))
        assertTrue("先判断设备是否支持 WebView", verify.contains("SiteVerifyHost.webViewAvailable(appCtx)"))
        assertTrue("同一时间只允许一个网页窗口", verify.contains("AtomicBoolean(false)"))
        assertTrue("销毁要挪到下一帧", verify.contains("android.os.Handler(android.os.Looper.getMainLooper()).post"))
        assertTrue("渲染优先级策略", verify.contains("setRendererPriorityPolicy"))
    }

    @Test
    fun tvStartingWindowIsBranded() {
        assertTrue(tvTheme.contains("""<item name="android:windowBackground">@drawable/tv_start</item>"""))
        assertTrue(tvThemeV31.contains("android:windowSplashScreenBackground"))
    }
}
