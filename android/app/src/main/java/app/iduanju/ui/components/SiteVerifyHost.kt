package app.iduanju.ui.components

import android.annotation.SuppressLint
import android.view.View
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.iduanju.ui.theme.IdjThemeColors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Visible user-interactive WebView verification modal (mirrors iOS `SiteVerifySheet`).
 * When a plugin encounters a Cloudflare/human verification interstitial, this opens a visible WebView
 * so the user can complete the verification directly, then syncs the resulting session cookies & UA.
 */
object SiteVerifyHost {
    data class Pending(
        val title: String,
        val url: String,
        /** 网盘扫码：登录 Cookie 一出现就自动完成，不用再按「完成」。 */
        val autoOnNetdiskLogin: Boolean = false,
        val finish: (cookies: String?, ua: String?) -> Unit,
    )

    var pending by mutableStateOf<Pending?>(null)
        private set

    /**
     * 非阻塞版本：给「站点操作返回登录页」这类场景用。设置后由 [SiteVerifyHostOverlay] 渲染，
     * 用户关闭窗口时回调一次；不阻塞调用线程，也不改变页面焦点。
     */
    fun show(title: String, url: String, autoOnNetdiskLogin: Boolean = false, onClosed: (cookies: String?) -> Unit = {}) {
        val finish: (String?, String?) -> Unit = { cookies, _ ->
            runCatching { onClosed(cookies) }
            mainHandler.post { pending = null }
        }
        mainHandler.post { pending = Pending(title = title, url = url, autoOnNetdiskLogin = autoOnNetdiskLogin, finish = finish) }
    }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 同时只允许一个网页窗口：TVBox 站点操作的弹窗和插件验证的弹窗如果叠加，
     * 后一个 WebView 会在前一个还在销毁时创建，某些盒子固件会直接崩在 WebView.init。
     */
    private val showing = AtomicBoolean(false)

    /** 设备是否真的能用 WebView：没有 WebView 的盒子必须直接走提示，不能去创建。 */
    fun webViewAvailable(ctx: android.content.Context): Boolean = runCatching {
        ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WEBVIEW) &&
            runCatching { CookieManager.getInstance() }.isSuccess
    }.getOrDefault(false)

    /**
     * Blocks the calling IO thread while the user completes verification in the visible WebView dialog.
     * Returns true if the user completed verification and cookies were synced, false on cancel/timeout.
     */
    fun requestUserVerificationBlocking(
        title: String,
        url: String,
        autoOnNetdiskLogin: Boolean = false,
        onSynced: (cookies: String, ua: String) -> Unit,
    ): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        synchronized(lock) {
            val latch = CountDownLatch(1)
            val completed = AtomicBoolean(false)
            val resultOk = AtomicBoolean(false)
            // 上一个窗口还没关（比如站点操作刚弹完）就先等它退出，避免两个 WebView 同时初始化。
            val waited = System.currentTimeMillis()
            while (!showing.compareAndSet(false, true)) {
                if (System.currentTimeMillis() - waited > 15_000) break
                Thread.sleep(100)
            }
            val finishFn: (String?, String?) -> Unit = { cookies, ua ->
                if (completed.compareAndSet(false, true)) {
                    if (cookies != null) {
                        onSynced(cookies, ua.orEmpty())
                        resultOk.set(true)
                    }
                    showing.set(false)
                    mainHandler.post { pending = null }
                    latch.countDown()
                }
            }
            mainHandler.post {
                pending = Pending(title = title, url = url, autoOnNetdiskLogin = autoOnNetdiskLogin, finish = finishFn)
            }
            latch.await(120, TimeUnit.SECONDS)
            if (completed.compareAndSet(false, true)) {
                showing.set(false)
                mainHandler.post { pending = null }
            }
            return resultOk.get()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteVerifyHostOverlay() {
    val req = SiteVerifyHost.pending ?: return
    val c = IdjThemeColors
    var webView by remember(req) { mutableStateOf<WebView?>(null) }
    var pageTitle by remember(req) { mutableStateOf("") }
    val appCtx = LocalContext.current.applicationContext
    val isTv = LocalTvMode.current
    val doneFocus = remember(req) { FocusRequester() }
    // 电视端对话框是独立窗口：挂载后主动把焦点落到「完成」，只作用于本对话框，
    // 关闭后焦点回到原来的页面节点，不动全局焦点链。
    // 第 4 批：等节点真正挂载再请求，不再 8 次 × 120ms 盲重试。
    val landing = rememberTvFocusLanding("site-verify")
    LaunchedEffect(req) {
        if (!isTv) return@LaunchedEffect
        landing.await("site-verify:done", doneFocus)
    }

    fun completeWithCurrentCookies() {
        val cm = CookieManager.getInstance()
        runCatching { cm.flush() }
        val cookies = runCatching { cm.getCookie(req.url) }.getOrNull().orEmpty()
        val ua = runCatching { webView?.settings?.userAgentString }.getOrNull().orEmpty()
        req.finish(cookies, ua)
    }

    // 网盘扫码：手机上确认后 Cookie 会立刻落到 WebView，界面自动完成并关闭，不需要再按「完成」。
    LaunchedEffect(req) {
        if (!req.autoOnNetdiskLogin) return@LaunchedEffect
        repeat(120) {
            kotlinx.coroutines.delay(1_500)
            if (app.iduanju.tvbox.NetdiskAuth.hasSession(req.url)) {
                kotlinx.coroutines.delay(600)
                completeWithCurrentCookies()
                return@LaunchedEffect
            }
        }
    }

    Dialog(
        onDismissRequest = { req.finish(null, null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(c.bg)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassTextButton("取消", color = c.secondary, fontSize = 16.sp) { req.finish(null, null) }
                Text(
                    "${req.title} · 站点验证",
                    color = c.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                GlassTextButton(
                    "完成", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = if (isTv) Modifier.tvFocusMount("site-verify:done", doneFocus).focusRequester(doneFocus) else Modifier,
                ) { completeWithCurrentCookies() }
            }
            Hairline()
            Row(
                Modifier.fillMaxWidth().background(c.glass).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Shield, null, Modifier.size(18.dp), tint = c.accentWarm)
                Text(
                    if (pageTitle.isNotEmpty()) "请在下方完成人机验证后点击右上角「完成」 · $pageTitle"
                    else "请在下方页面完成人机验证，验证通过后点击右上角「完成」返回",
                    color = c.secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val created = remember(req) {
                // 部分电视盒子没有可用的 WebView 实现：创建失败只显示提示，不能让进程退出。
                if (!SiteVerifyHost.webViewAvailable(appCtx)) null else runCatching { createPage(appCtx) }.getOrNull()
            }
            if (created == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "此设备没有可用的网页组件，无法在这里完成登录。\n请改用手机版登录后，通过备份迁移会话。",
                        color = c.secondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                    )
                }
            } else {
                AndroidView(
                    factory = {
                        created.apply {
                            webChromeClient = object : WebChromeClient() {
                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) pageTitle = title
                                }

                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    runCatching { CookieManager.getInstance().flush() }
                                }

                                // 渲染进程被系统回收：只提示重开，不让异常冒到进程（老盒子上很常见）。
                                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                    runCatching { webView = null; view.destroy() }
                                    req.finish(null, null)
                                    return true
                                }

                                override fun onReceivedSslError(
                                    view: WebView, handler: android.webkit.SslErrorHandler,
                                    error: android.net.http.SslError,
                                ) = handler.cancel()
                            }
                            webView = this
                            loadUrl(req.url)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }

    DisposableEffect(req) {
        onDispose {
            // 不在组合期销毁：Compose 会在切屏/对话框重建时立即 dispose，此时 WebView 还可能被系统绘制。
            // 统一挪到下一帧主线程回收，等价于 FongMi 的 stop(false) → 稍后 destroy。
            val dying = webView
            webView = null
            if (dying != null) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching {
                        dying.stopLoading()
                        dying.loadUrl("about:blank")
                        (dying.parent as? android.view.ViewGroup)?.removeView(dying)
                        dying.removeAllViews()
                        dying.destroy()
                    }
                }
            }
        }
    }
}

/** WebView 只允许在主线程创建；设置项在这里一次配齐，扫码页需要 JS 与 DOM 存储。 */
@SuppressLint("SetJavaScriptEnabled")
private fun createPage(ctx: android.content.Context): WebView = WebView(ctx).apply {
    setLayerType(View.LAYER_TYPE_HARDWARE, null)
    // WebView 内部崩溃只关掉这个页面，不连带把整个播放/列表进程杀掉（FongMi 的 CustomWebView 同策略）。
    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(this, true)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.databaseEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
}
