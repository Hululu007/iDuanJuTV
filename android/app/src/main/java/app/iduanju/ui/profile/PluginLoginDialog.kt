package app.iduanju.ui.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.iduanju.IdjApp
import app.iduanju.plugin.PluginQrSession
import app.iduanju.plugin.PluginQrStatus
import app.iduanju.tvbox.QrCodeImage
import app.iduanju.ui.components.*
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 通用 idj1 片源插件登录对话框（电视优先扫码）。
 *
 * - 有 `authQrStart/authQrPoll`：电视展示二维码，手机官方 App 扫码确认；
 * - 仅声明 `loginUrl`：手机/平板保留网页登录；电视提示改用扫码或手机端登录；
 * - 焦点只在对话框内部串联（刷新 ↔ 关闭），不触碰全局焦点体系。
 */
@Composable
fun PluginLoginDialog(
    pluginId: String,
    onDismiss: () -> Unit,
    onLoggedIn: (String) -> Unit = {},
) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val accounts = ia.pluginAccounts
    val scope = rememberCoroutineScope()
    val isTv = LocalTvMode.current
    val pluginName = remember(pluginId) { ia.plugins.manifest(pluginId)?.name ?: "插件" }
    val supportsQr = remember(pluginId) { accounts.supportsQrLogin(pluginId) }
    val webUrl = remember(pluginId) { accounts.loginUrl(pluginId) }

    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrUrl by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf(if (supportsQr) "正在获取登录二维码…" else "该插件未提供扫码登录") }
    var expired by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    val refreshFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }

    // 电视：对话框是独立窗口，等节点挂载后再落焦点；只在本对话框内，不动页面焦点。
    // 第 4 批：改为挂载等待，不再 10 次 × 120ms 盲重试。
    val landing = rememberTvFocusLanding("plugin-login:$pluginId")
    LaunchedEffect(Unit) {
        if (!isTv) return@LaunchedEffect
        landing.await("plugin-login:close", closeFocus)
    }

    fun launchWebLogin() {
        val url = webUrl ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                SiteVerifyHost.requestUserVerificationBlocking("$pluginName 登录", url) { rawCookies, ua ->
                    ia.plugins.importWebCookies(pluginId, url, rawCookies, ua)
                }
            }
            if (ok) {
                val prof = accounts.refreshProfile(pluginId, pullAfter = true)
                if (prof != null) {
                    onLoggedIn(prof.nickname)
                    onDismiss()
                } else {
                    GlassToast.show("未检测到有效登录态，请完成网页登录后再试")
                }
            }
        }
    }

    LaunchedEffect(pluginId, generation, supportsQr) {
        if (!supportsQr) return@LaunchedEffect
        loading = true
        expired = false
        errorText = null
        statusText = "正在获取登录二维码…"
        qrBitmap = null
        qrUrl = null
        val session: PluginQrSession = try {
            accounts.startQrLogin(pluginId)
        } catch (e: Exception) {
            loading = false
            errorText = (e as? app.iduanju.core.plugin.PluginException)?.friendly ?: (e.message ?: "获取二维码失败")
            return@LaunchedEffect
        }
        // 二维码可能很大，TV 低端机直接主线程 BitmapFactory.decodeByteArray 会慢甚至 OOM；
        // 限尺寸 + IO 线程解码，避免登录弹窗把应用拖死。
        qrBitmap = session.qrImageBase64?.let { withContext(Dispatchers.IO) { decodeBase64Bitmap(it) } }
        qrUrl = if (qrBitmap == null) session.qrUrl else null
        loading = false
        statusText = "请使用对应官方 App 扫码并在手机上确认登录"
        val deadline = System.currentTimeMillis() + session.expiresIn * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(2_000L)
            when (val st = accounts.pollQrLogin(session)) {
                is PluginQrStatus.Waiting -> statusText = "请使用对应官方 App 扫码并在手机上确认登录"
                is PluginQrStatus.Scanned -> statusText = "已扫码，请在手机上点击确认…"
                is PluginQrStatus.Confirmed -> {
                    statusText = "登录成功，正在同步账号信息…"
                    val prof = accounts.refreshProfile(pluginId, pullAfter = true)
                    if (prof == null) accounts.setFallbackProfile(pluginId, "$pluginName（已登录）", subtitle = "已扫码登录")
                    onLoggedIn(prof?.nickname ?: pluginName)
                    onDismiss()
                    return@LaunchedEffect
                }
                is PluginQrStatus.Expired -> {
                    expired = true
                    statusText = "二维码已过期，请点击刷新"
                    return@LaunchedEffect
                }
                is PluginQrStatus.Failed -> statusText = st.message
            }
        }
        expired = true
        statusText = "二维码已过期，请点击刷新"
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = if (isTv) 460.dp else 380.dp)
                .fillMaxWidth()
                .glassSurface(RoundedCornerShape(24.dp), shadowRadius = 24.dp, fallbackAlpha = 2.4f)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("$pluginName 登录", color = c.text, fontSize = if (isTv) 22.sp else 19.sp, fontWeight = FontWeight.Bold)
            Text(
                when {
                    supportsQr -> "电视上显示二维码，手机扫码确认；登录会话只保存在该插件容器内"
                    webUrl != null && !isTv -> "该插件未提供扫码协议，可打开网页登录"
                    else -> "该插件未提供扫码登录；请在手机版完成登录后，用备份迁移会话"
                },
                color = c.secondary, fontSize = if (isTv) 14.sp else 13.sp, textAlign = TextAlign.Center,
            )

            if (supportsQr) {
                Box(
                    Modifier.size(if (isTv) 248.dp else 220.dp).clip(RoundedCornerShape(18.dp)).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = qrBitmap
                    val url = qrUrl
                    if (bmp != null) {
                        Image(bmp.asImageBitmap(), "登录二维码",
                            Modifier.size(if (isTv) 220.dp else 196.dp).alpha(if (expired) 0.25f else 1f),
                            contentScale = ContentScale.Fit)
                    } else if (url != null) {
                        QrCodeImage(url, Modifier.size(if (isTv) 220.dp else 196.dp).alpha(if (expired) 0.25f else 1f))
                    } else if (loading) {
                        GlassSpinner(size = 28.dp)
                    }
                    if (expired) GlassButton("重新获取二维码", size = ButtonSize.Small) { generation++ }
                }
            }

            Text(
                errorText ?: statusText,
                color = if (errorText != null) c.danger else c.secondary,
                fontSize = if (isTv) 15.sp else 13.sp,
                textAlign = TextAlign.Center,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (supportsQr) {
                    GlassButton(
                        "重新获取", tone = ButtonTone.Glass, size = ButtonSize.Small, enabled = !loading,
                        modifier = if (isTv) Modifier.tvFocusMount("plugin-login:refresh", refreshFocus).focusRequester(refreshFocus) else Modifier,
                        focusUp = closeFocus.takeIf { isTv }, focusDown = closeFocus.takeIf { isTv },
                    ) { generation++ }
                }
                if (webUrl != null && !isTv) {
                    GlassButton("打开网页登录", tone = ButtonTone.Glass, size = ButtonSize.Small) { launchWebLogin() }
                }
                GlassButton(
                    "关闭", tone = ButtonTone.Glass, size = ButtonSize.Small,
                    modifier = if (isTv) Modifier.tvFocusMount("plugin-login:close", closeFocus).focusRequester(closeFocus) else Modifier,
                    focusUp = refreshFocus.takeIf { isTv }, focusDown = refreshFocus.takeIf { isTv },
                    onClick = onDismiss,
                )
            }

            Text(
                "登录后可同步该片源的云端观看历史与收藏；本地记录始终保留。",
                color = c.tertiary, fontSize = if (isTv) 13.sp else 11.sp, textAlign = TextAlign.Center,
            )
        }
    }
}

private fun decodeBase64Bitmap(b64: String): Bitmap? = runCatching {
    val bytes = Base64.decode(b64, Base64.DEFAULT)
    if (bytes.isEmpty()) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val target = 512 // 展示区域最大 248dp * 2 字体缩放，足够扫码
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= target || bounds.outHeight / (sample * 2) >= target) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565 // TV 盒子内存紧张，二维码不需要 alpha
    })
}.getOrNull()
