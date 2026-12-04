package app.iduanju.data

import app.iduanju.core.tvbox.HttpIn
import app.iduanju.core.tvbox.LocalServer
import app.iduanju.core.tvbox.ProxyReply
import com.github.catvod.utils.Util as CatUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

/**
 * 局域网备份通道（电视友好）：
 *  - 导入：电视显示二维码 → 手机打开网页选择 `.idjbackup` → 原样 POST 上来 → 电视自动恢复；
 *  - 导出：手机打开网页直接下载电视生成的备份文件。
 *
 * 与扫码导入同一套安全模型：一次性 token、仅对话框打开期间监听、关闭即停。
 */
class BackupTransfer(
    val mode: Mode,
    private val archive: ByteArray? = null,
    private val token: String = newToken(),
    ports: List<Int> = (9990..9999).toList(),
) {
    enum class Mode { Export, Import }

    private val server = LocalServer("idj-backup", false, ports, ::route)
    val uploads = Channel<ByteArray>(capacity = 1)
    /** 导出模式：文件流真正写完并关闭后发一次信号，用于自动关闭电视端窗口。 */
    val downloads = Channel<Unit>(capacity = 1)
    var content: String? = null
        private set

    suspend fun start(): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val port = server.start()
        if (port == 0) return@withContext null to "端口被占用"
        val ip = CatUtil.getIp()
        if (ip == "127.0.0.1") null to "没有连接局域网"
        else {
            content = "http://$ip:$port/backup?token=$token"
            "$ip:$port" to null
        }
    }

    fun stop() = server.stop()

    fun route(r: HttpIn): ProxyReply {
        val ok = r.query["token"] == token
        if (!ok) return ProxyReply.text("not found", 404)
        return when {
            r.path == "/backup" && r.method == "GET" -> html(pageHtml())
            r.path == "/backup/file" && r.method == "GET" && mode == Mode.Export && archive != null ->
                ProxyReply(200, "application/octet-stream", signalOnClose(ByteArrayInputStream(archive), archive.size.toLong()), length = archive.size.toLong(), headers = mapOf(
                    "Content-Disposition" to "attachment; filename=\"${AppBackup.defaultFileName()}\"",
                ))
            r.path == "/backup/upload" && r.method == "POST" -> {
                val body = r.body
                when {
                    body.isEmpty() -> html(resultHtml(false, "收到的文件为空"))
                    body.size > (4 shl 20) -> html(resultHtml(false, "文件超过 4MB；请改用「从备份文件恢复」（文件选择器）"))
                    !AppBackup.isBackupData(body) -> html(resultHtml(false, "不是 .idjbackup 备份文件"))
                    uploads.trySend(body).isSuccess -> html(resultHtml(true, "电视已收到备份，正在合并恢复…"))
                    else -> html(resultHtml(false, "电视正在处理上一个文件，请稍后再试"))
                }
            }
            else -> ProxyReply.text("not found", 404)
        }
    }

    private fun pageHtml(): String = if (mode == Mode.Export) """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>i短剧 · 导出备份</title><style>
        body{font-family:-apple-system,sans-serif;margin:0;padding:24px;background:#111317;color:#eef0f3}
        h2{font-size:18px;margin:0 0 14px}p{color:#adb5bf;font-size:13px;line-height:1.6}
        a.btn{display:block;text-align:center;padding:14px;border-radius:12px;background:#8ab4ff;color:#0d1b36;
        font-size:16px;font-weight:600;text-decoration:none;margin:18px 0}</style></head><body>
        <h2>导出电视备份</h2>
        <p>点击下载后，把文件保存到手机；在另一台电视上可用「从手机导入」恢复。</p>
        <a class="btn" href="/backup/file?token=$token">下载 ${AppBackup.defaultFileName()}</a>
        <p>下载完成后可关闭本页。电视上的二维码窗口会自动关闭。</p>
        </body></html>
    """.trimIndent() else """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>i短剧 · 导入备份</title><style>
        body{font-family:-apple-system,sans-serif;margin:0;padding:24px;background:#111317;color:#eef0f3}
        h2{font-size:18px;margin:0 0 14px}p{color:#adb5bf;font-size:13px;line-height:1.6}
        input{width:100%;box-sizing:border-box;padding:12px;border:1px solid #393d42;border-radius:10px;background:#1c1f25;color:#eef0f3;font-size:15px;margin-bottom:12px}
        button{width:100%;padding:14px;border:0;border-radius:12px;background:#8ab4ff;color:#0d1b36;font-size:16px;font-weight:600}
        #s{margin-top:14px;font-size:14px;color:#8ab4ff;min-height:20px}</style></head><body>
        <h2>导入备份到电视</h2>
        <p>选择手机上的 <b>.idjbackup</b> 文件，电视会自动合并恢复；不会被要求再按遥控器确认。</p>
        <input id="f" type="file" accept=".idjbackup,application/octet-stream,*/*">
        <button onclick="up()">上传并恢复</button>
        <div id="s"></div>
        <script>
        async function up(){
          const f=document.getElementById('f').files[0];
          const s=document.getElementById('s');
          if(!f){s.textContent='请先选择备份文件';return}
          if(f.size>4*1024*1024){s.textContent='文件超过 4MB；请在电视上改用「从备份文件恢复」';return}
          s.textContent='正在上传 '+Math.round(f.size/1024)+' KB…';
          try{
            const r=await fetch('/backup/upload?token=$token',{method:'POST',body:f});
            s.textContent=await r.text();
          }catch(e){s.textContent='上传失败：'+e}
        }
        </script></body></html>
    """.trimIndent()

    private fun signalOnClose(src: InputStream, expected: Long): InputStream = object : FilterInputStream(src) {
        private var signaled = false
        private var read = 0L
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) read += n
            return n
        }
        override fun close() {
            // 只有完整读完才认为下载成功；手机中途取消时不让电视窗口提前关闭。
            if (!signaled && read >= expected) {
                signaled = true
                downloads.trySend(Unit)
            }
            super.close()
        }
    }

    private fun resultHtml(ok: Boolean, text: String) = """
        <meta charset="utf-8"><body style="font-family:-apple-system,sans-serif;background:#111317;color:#eef0f3;padding:24px">
        <p style="font-size:18px">${if (ok) "✅" else "⚠️"} $text</p>
        <p style="color:#adb5bf;font-size:13px">${if (ok) "电视会自动关闭扫码窗口并提示恢复结果。" else "请返回上一页重试。"}</p>
        </body>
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
