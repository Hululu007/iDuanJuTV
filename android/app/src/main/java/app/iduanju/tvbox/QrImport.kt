package app.iduanju.tvbox

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.core.tvbox.HttpIn
import app.iduanju.core.tvbox.LocalServer
import app.iduanju.core.tvbox.ProxyReply
import app.iduanju.ui.theme.IdjThemeColors
import com.github.catvod.utils.Util as CatUtil
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.InetAddress

/**
 * 局域网「扫码添加」服务（参考 WebHTV 的扫码推送）：电视展示二维码，手机微信扫码打开一个
 * 轻量网页，粘贴配置地址或配置内容推送到电视，电视端按普通导入流程处理。
 *
 * 安全模型：二维码里带一次性随机 token（每次打开对话框重新生成），token 不对就 404；
 * 服务器只在开启导入时运行，关闭即停；与 LAN 桥接（9979）共用 [LocalServer] 的防护。
 */
class QrImportServer(
    private val token: String = newToken(),
    ports: List<Int> = (9980..9989).toList(),
    private val title: String = "添加配置",
    /** 手机页提示（占位符说明）；默认是配置 JSON / M3U 文案，WebDAV 等场景可换。 */
    private val hint: String = "电视与手机需在同一 Wi-Fi；推送后电视会自动开始导入，无需在电视上再按确认。",
    private val textPlaceholder: String = "或粘贴配置 JSON / M3U / TXT 频道列表",
    private val rows: Int = 6,
) {
    private val server = LocalServer("tvbox-qr", false, ports, ::route)

    /** 推送队列：手机推来的配置地址或粘贴内容，由配置页消费。 */
    val pushes = Channel<String>(capacity = 8)

    /** 二维码内容（完整地址），start 成功后才有值。 */
    var content: String? = null
        private set

    /** 二维码里的预填内容（手机页打开即带出），空串表示不预填。 */
    private var prefill = ""

    /** 绑定局域网端口；返回 (二维码地址 "ip:port", 错误提示)。[prefill] 写入二维码 URL，手机页直接回填。 */
    suspend fun start(prefill: String = ""): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val port = server.start()
        if (port == 0) return@withContext null to "端口被占用"
        val ip = CatUtil.getIp()
        if (ip == "127.0.0.1") null to "没有连接局域网"
        else {
            this@QrImportServer.prefill = prefill
            content = "http://$ip:$port/qr?token=$token" +
                if (prefill.isBlank()) "" else "&prefill=" + java.net.URLEncoder.encode(prefill, "UTF-8")
            "$ip:$port" to null
        }
    }

    fun stop() = server.stop()

    /** 纯函数路由（可单测）：token 不对一律 404，不暴露服务存在。 */
    fun route(r: HttpIn): ProxyReply {
        val ok = r.query["token"] == token
        val page = ok && r.path == "/qr"
        val push = ok && r.path == "/qr/push"
        return when {
            page && r.method == "GET" -> html(pageHtml(r.query["prefill"] ?: prefill))
            push && r.method == "POST" -> {
                // 表单正文（x-www-form-urlencoded）已在 LocalServer.read 里并入 query。
                val value = (r.query["url"] ?: r.query["text"]).orEmpty().trim()
                if (value.isEmpty()) html("<meta charset=\"utf-8\"><p>内容为空</p><p><a href=\"/qr?token=$token\">返回</a></p>")
                else {
                    pushes.trySend(value)
                    html(doneHtml())
                }
            }
            else -> ProxyReply.text("not found", 404)
        }
    }

    private fun pageHtml(prefill: String = "") = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>i短剧 · $title</title><style>
        body{font-family:-apple-system,sans-serif;margin:0;padding:24px;background:#111317;color:#eef0f3}
        h2{font-size:18px;margin:0 0 16px}
        input,textarea{width:100%;box-sizing:border-box;padding:12px;border:1px solid #393d42;border-radius:10px;background:#1c1f25;color:#eef0f3;font-size:16px;margin-bottom:12px}
        button{width:100%;padding:13px;border:0;border-radius:12px;background:#8ab4ff;color:#0d1b36;font-size:16px;font-weight:600}
        p{color:#adb5bf;font-size:13px;line-height:1.6}</style></head><body>
        <h2>推送到电视 · i短剧 · $title</h2>
        <form method="post" action="/qr/push?token=$token">
        <input name="url" placeholder="配置地址（http(s):// 或 clan://）" value="${esc(prefill)}">
        <textarea name="text" rows="$rows" placeholder="$textPlaceholder">${esc(prefill)}</textarea>
        <button type="submit">推送到电视</button>
        <p>$hint</p>
        </form></body></html>
    """.trimIndent()

    /** 极简 HTML 转义：预填内容来自本机配置（地址 / 账号 / 目录），仍避免破坏属性引号。 */
    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    private fun doneHtml() = """
        <meta charset="utf-8"><body style="font-family:-apple-system,sans-serif;background:#111317;color:#eef0f3;padding:24px">
        <p style="font-size:18px">✅ 已推送到电视</p>
        <p style="color:#adb5bf;font-size:13px">电视已自动开始导入，扫码窗口会自动关闭。</p>
        <p><a style="color:#8ab4ff" href="/qr?token=$token">继续添加</a></p></body>
    """.trimIndent()

    companion object {
        fun newToken(): String {
            val alphabet = "0123456789abcdef"
            return (0 until 12).map { alphabet.random() }.joinToString("")
        }

        private fun html(s: String) = s.toByteArray(Charsets.UTF_8).let { ProxyReply(200, "text/html; charset=utf-8", ByteArrayInputStream(it), length = it.size.toLong()) }
    }
}

/** 二维码（zxing core 纯 Java 生成，白底黑点，微信可扫）。 */
@Composable
fun QrCodeImage(content: String, modifier: Modifier = Modifier) {
    val matrix = remember(content) {
        runCatching { QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512, mapOf(EncodeHintType.MARGIN to 2)) }.getOrNull()
    }
    if (matrix == null) {
        androidx.compose.foundation.layout.Box(modifier.aspectRatio(1f))
        return
    }
    Canvas(modifier.aspectRatio(1f)) {
        drawRect(Color.White)
        val n = matrix.width
        val cell = size.width / n
        for (y in 0 until matrix.height) for (x in 0 until n) {
            if (matrix.get(x, y)) drawRect(Color.Black, topLeft = Offset(x * cell, y * cell), size = Size(cell, cell))
        }
    }
}

/** 扫码导入对话框：展示二维码 + 状态 + 最近一次导入结果；关闭时停掉局域网服务。 */
@Composable
fun QrImportDialog(
    server: QrImportServer,
    notice: Pair<String, Boolean>?,
    onPush: (String) -> Unit,
    onDismiss: () -> Unit,
    prefill: String = "",
) {
    val c = IdjThemeColors
    var address by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server) {
        launch { for (v in server.pushes) onPush(v) }
        val (a, e) = server.start(prefill)
        address = a
        error = e
    }
    DisposableEffect(server) { onDispose { server.stop() } }
    TvDialog("扫码导入", "关闭", onConfirm = onDismiss, onDismiss = onDismiss, dismiss = null) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                error != null -> Text(error.orEmpty(), color = c.accentWarm, fontSize = 14.sp, lineHeight = 20.sp)
                address != null -> {
                    QrCodeImage(server.content.orEmpty(), Modifier.size(200.dp))
                    Text("微信扫码，或手机浏览器打开", color = c.secondary, fontSize = 13.sp)
                    Text(address.orEmpty(), color = c.secondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                else -> Text("正在启动…", color = c.secondary, fontSize = 13.sp)
            }
            notice?.let { (text, bad) -> Text(text, color = if (bad) c.accentWarm else c.ok, fontSize = 13.sp, lineHeight = 19.sp) }
            Text("电视与手机需在同一局域网；手机推送后会自动关闭本窗口并按普通导入流程执行。", color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
