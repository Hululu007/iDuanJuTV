package app.iduanju.ui.search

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
import app.iduanju.tvbox.QrCodeImage
import app.iduanju.tvbox.TvDialog
import app.iduanju.ui.theme.IdjThemeColors
import com.github.catvod.utils.Util as CatUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * 电视端「扫码输入搜索」：电视展示二维码，手机在同一局域网打开网页输入关键词，
 * 关键词回推到电视后直接发起搜索。与 QrImportServer 同一套一次性 token + LocalServer 防护，
 * 只在对话框打开时监听，关闭即停。
 */
class QrSearchServer(private val token: String = newToken(), ports: List<Int> = (9990..9999).toList()) {
    private val server = LocalServer("idj-qr-search", false, ports, ::route)
    val pushes = Channel<String>(capacity = 4)

    var content: String? = null
        private set

    suspend fun start(): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val port = server.start()
        if (port == 0) return@withContext null to "端口被占用，请重试"
        val ip = CatUtil.getIp()
        if (ip == "127.0.0.1") null to "电视未连接局域网"
        else {
            content = "http://$ip:$port/qr?token=$token"
            "$ip:$port" to null
        }
    }

    fun stop() = server.stop()

    fun route(r: HttpIn): ProxyReply {
        val ok = r.query["token"] == token
        return when {
            ok && r.path == "/qr" && r.method == "GET" -> html(pageHtml())
            ok && r.path == "/qr/push" && r.method == "POST" -> {
                val q = (r.query["q"] ?: r.query["text"]).orEmpty().trim().take(120)
                if (q.isEmpty()) html("<meta charset=\"utf-8\"><p>关键词为空</p><p><a href=\"/qr?token=$token\">返回</a></p>")
                else {
                    pushes.trySend(q)
                    html(doneHtml())
                }
            }
            else -> ProxyReply.text("not found", 404)
        }
    }

    private fun pageHtml() = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>i短剧 · 扫码搜索</title><style>
        body{font-family:-apple-system,sans-serif;margin:0;padding:24px;background:#111317;color:#eef0f3}
        h2{font-size:18px;margin:0 0 16px}
        input{width:100%;box-sizing:border-box;padding:12px;border:1px solid #393d42;border-radius:10px;background:#1c1f25;color:#eef0f3;font-size:16px;margin-bottom:12px}
        button{width:100%;padding:13px;border:0;border-radius:12px;background:#8ab4ff;color:#0d1b36;font-size:16px;font-weight:600}
        p{color:#adb5bf;font-size:13px;line-height:1.6}</style></head><body>
        <h2>扫码搜索 · i短剧</h2>
        <form method="post" action="/qr/push?token=$token">
        <input name="q" placeholder="输入要搜索的短剧 / 演员" autofocus>
        <button type="submit">在电视上搜索</button>
        <p>电视与手机需在同一 Wi-Fi；提交后电视会自动填入关键词并开始搜索。</p>
        </form></body></html>
    """.trimIndent()

    private fun doneHtml() = """
        <meta charset="utf-8"><body style="font-family:-apple-system,sans-serif;background:#111317;color:#eef0f3;padding:24px">
        <p style="font-size:18px">✅ 已发送到电视</p>
        <p><a style="color:#8ab4ff" href="/qr?token=$token">继续搜索</a></p></body>
    """.trimIndent()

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

@Composable
fun QrSearchDialog(server: QrSearchServer, onPush: (String) -> Unit, onDismiss: () -> Unit) {
    val c = IdjThemeColors
    var address by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server) {
        launch { for (v in server.pushes) onPush(v) }
        val (a, e) = server.start()
        address = a
        error = e
    }
    DisposableEffect(server) { onDispose { server.stop() } }
    TvDialog("扫码搜索", "关闭", onConfirm = onDismiss, onDismiss = onDismiss, dismiss = null) {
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
            Text("电视与手机需在同一局域网；提交关键词后电视会自动搜索。", color = c.secondary, fontSize = 12.sp,
                lineHeight = 17.sp, textAlign = TextAlign.Center)
        }
    }
}
