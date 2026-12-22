package app.iduanju.tvbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.core.tvbox.HttpIn
import app.iduanju.core.tvbox.LocalServer
import app.iduanju.core.tvbox.ProxyReply
import app.iduanju.ui.theme.IdjThemeColors
import com.github.catvod.utils.Util as CatUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * 电视端「扫码输入」通用通道（参考 iDuanJu-latest 的 `TvLanInputServer`）。
 *
 * 与 [QrImportServer] 的区别：那个面向「推一个配置地址 / 订阅链接」，这个面向「填一个普通输入框」——
 * 服务器地址、账号、密码、搜索关键词、任意长文本都能走同一条通道，不需要为每个字段单独写服务。
 *
 * 安全与生命周期：
 * - 每次打开弹层生成一次性 token，token 不对一律 404，不暴露服务存在；
 * - 只在弹层打开期间监听随机端口，弹层关闭立即释放端口与线程；
 * - 手机提交后 `submitNow=true` 时，由调用方关闭弹层并直接提交，电视端不需要再按确认。
 */
class QrInputServer(
    private val title: String = "输入内容",
    private val hint: String = "",
    private val placeholder: String = "",
    private val isSecret: Boolean = false,
    private val multiline: Boolean = false,
    private val initialValueProvider: () -> String = { "" },
    ports: List<Int> = (10020..10039).toList(),
    private val token: String = newToken(),
) {
    private val server = LocalServer("idj-qr-input", false, ports, ::route)

    /** 手机推来的值：`submit` 为 true 表示「推送并提交」，调用方应关闭弹层后直接落地。 */
    val pushes = Channel<Pair<String, Boolean>>(capacity = 4)

    /** 二维码内容（完整地址），[start] 成功后才有值。 */
    var content: String? = null
        private set

    /** 绑定局域网端口；返回 (二维码地址 "ip:port", 错误提示)。 */
    suspend fun start(): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val port = server.start()
        if (port == 0) return@withContext null to "端口被占用，请重试"
        val ip = CatUtil.getIp()
        if (ip == "127.0.0.1") null to "电视未连接局域网，请把手机与电视接到同一 Wi-Fi"
        else {
            content = "http://$ip:$port/qr?token=$token"
            "$ip:$port" to null
        }
    }

    fun stop() = server.stop()

    /** 纯函数路由（可单测）：token 不对一律 404。 */
    fun route(r: HttpIn): ProxyReply {
        val ok = r.query["token"] == token
        return when {
            ok && r.path == "/qr" && r.method == "GET" -> html(pageHtml())
            ok && r.path == "/qr/push" && r.method == "POST" -> {
                val value = (r.query["v"] ?: r.query["text"] ?: r.query["url"]).orEmpty()
                val submit = r.query["submit"] == "1"
                if (value.isBlank()) html("<meta charset=\"utf-8\"><p>内容为空</p><p><a href=\"/qr?token=$token\">返回</a></p>")
                else {
                    // 手机端输入框常带首尾空格 / 换行：入队前去掉，避免电视端校验失败。
                    pushes.trySend(value.trim() to submit)
                    html(doneHtml(submit))
                }
            }
            else -> ProxyReply.text("not found", 404)
        }
    }

    private fun pageHtml(): String {
        val prefill = if (isSecret) "" else runCatching(initialValueProvider).getOrDefault("")
        val input = if (isSecret) {
            """<input id="v" name="v" type="password" autocomplete="off" placeholder="${esc(placeholder)}" />"""
        } else if (multiline) {
            """<textarea id="v" name="v" rows="4" placeholder="${esc(placeholder)}">${esc(prefill)}</textarea>"""
        } else {
            """<input id="v" name="v" value="${esc(prefill)}" placeholder="${esc(placeholder)}" autofocus />"""
        }
        return """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>i短剧 · $title</title><style>
        body{font-family:-apple-system,sans-serif;margin:0;padding:24px;background:#141414;color:#f7f3ea}
        h2{font-size:18px;margin:0 0 16px}
        input,textarea{width:100%;box-sizing:border-box;padding:12px;border:1px solid #3a342c;border-radius:10px;background:#1f1f1f;color:#f7f3ea;font-size:16px;margin-bottom:12px}
        button{width:100%;padding:13px;border:0;border-radius:12px;background:#ff7a1a;color:#1f1405;font-size:16px;font-weight:600}
        p{color:#cfc8ba;font-size:13px;line-height:1.6}</style></head><body>
        <h2>扫码填写 · i短剧 · ${esc(title)}</h2>
        <form method="post" action="/qr/push?token=$token{{SECRET_tkb8r9mz}}" onsubmit="return true">
        $input
        <button type="submit">推送并提交</button>
        <p>${esc(hint.ifEmpty { "电视与手机需在同一 Wi-Fi；点上面的按钮后电视会自动填入并提交，无需再按确认。" })}</p>
        </form></body></html>
        """.trimIndent()
    }

    private fun doneHtml(submit: Boolean) = """
        <meta charset="utf-8"><body style="font-family:-apple-system,sans-serif;background:#141414;color:#f7f3ea;padding:24px">
        <p style="font-size:18px">✅ 已推送到电视</p>
        <p style="color:#cfc8ba;font-size:13px">${if (submit) "电视已自动填入并提交。" else "电视已填入，请在电视上确认。"}</p>
        <p><a style="color:#ff7a1a" href="/qr?token=$token">继续填写</a></p></body>
    """.trimIndent()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        fun newToken(): String {
            val alphabet = "0123456789abcdef"
            return (0 until 12).map { alphabet.random() }.joinToString("")
        }

        private fun html(s: String) = s.toByteArray(Charsets.UTF_8).let {
            ProxyReply(200, "text/html; charset=utf-8", ByteArrayInputStream(it), length = it.size.toLong())
        }
    }
}

/**
 * 扫码填写弹层：二维码 + 状态。
 * 手机提交后 [onPush] 收到 `(值, submitNow)`；`submitNow` 为真时调用方应关闭本弹层并直接提交。
 */
@Composable
fun QrInputDialog(
    server: QrInputServer,
    onPush: (value: String, submitNow: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = IdjThemeColors
    var address by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server) {
        launch { for ((value, submit) in server.pushes) onPush(value, submit) }
        val (a, e) = server.start()
        address = a
        error = e
    }
    DisposableEffect(server) { onDispose { server.stop() } }
    TvDialog("扫码填写", "关闭", onConfirm = onDismiss, onDismiss = onDismiss, dismiss = null) {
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
            Text(
                "电视与手机需在同一局域网；手机点「推送并提交」后本窗口自动关闭。",
                color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
            )
        }
    }
}
