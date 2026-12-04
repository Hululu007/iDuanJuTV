package app.iduanju.tv

import app.iduanju.core.tvbox.HttpIn
import app.iduanju.tvbox.QrImportServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * 扫码导入服务契约：token 不对一律 404（不暴露服务存在）；页面与推送端点都要 token；
 * 推送内容原样进入队列（表单 url/text 已由 LocalServer 并入 query）；空内容不进队列。
 */
class TvQrImportContractTest {

    private val token = "abcd1234c0de"
    private val server = QrImportServer(token = token)

    private fun req(method: String, path: String, query: Map<String, String>, body: ByteArray = ByteArray(0)) =
        HttpIn(method, path, "", query, emptyMap(), body, InetAddress.getLoopbackAddress())

    @Test
    fun wrongToken_is404_everywhere() {
        assertEquals(404, server.route(req("GET", "/qr", mapOf("token" to "wrong"))).code)
        assertEquals(404, server.route(req("POST", "/qr/push", mapOf("token" to "wrong", "url" to "http://a/b"))).code)
        assertEquals("token 错误时不得把内容放进队列", assertNull(server.pushes.tryReceive().getOrNull()), Unit)
    }

    @Test
    fun page_servedAsHtml_withRightToken() {
        val page = server.route(req("GET", "/qr", mapOf("token" to token)))
        assertEquals(200, page.code)
        assertTrue("必须是 HTML 页面（微信 webview 渲染）", page.type.startsWith("text/html"))
    }

    @Test
    fun push_enqueuesUrlAndRepliesOk() {
        val rep = server.route(req("POST", "/qr/push", mapOf("token" to token, "url" to "http://example.com/c.json")))
        assertEquals(200, rep.code)
        assertEquals("http://example.com/c.json", server.pushes.tryReceive().getOrNull())
    }

    @Test
    fun push_textFormAlsoAccepted() {
        server.route(req("POST", "/qr/push", mapOf("token" to token, "text" to "{\"sites\":[]}")))
        assertEquals("{\"sites\":[]}", server.pushes.tryReceive().getOrNull())
    }

    @Test
    fun push_emptyContent_notEnqueued() {
        val rep = server.route(req("POST", "/qr/push", mapOf("token" to token, "url" to "  ")))
        assertEquals(200, rep.code)
        assertEquals("空内容不进队列", assertNull(server.pushes.tryReceive().getOrNull()), Unit)
    }

    @Test
    fun unknownPath_is404() {
        assertEquals(404, server.route(req("GET", "/other", mapOf("token" to token))).code)
    }

    private fun body(rep: app.iduanju.core.tvbox.ProxyReply): String =
        rep.body.readBytes().toString(Charsets.UTF_8)

    @Test
    fun pageWithoutPrefill_leavesFieldsEmpty() {
        val html = body(server.route(req("GET", "/qr", mapOf("token" to token))))
        assertTrue("未预填时 textarea 必须为空", html.contains("rows=\"6\" placeholder=\"或粘贴配置 JSON / M3U / TXT 频道列表\"></textarea>"))
    }

    @Test
    fun pageWithPrefill_fillsBothFields() {
        val html = body(server.route(req("GET", "/qr", mapOf("token" to token, "prefill" to "https://dav.jianguoyun.com/dav/|||iDuanJu"))))
        assertTrue("预填内容必须进 textarea", html.contains(">https://dav.jianguoyun.com/dav/|||iDuanJu</textarea>"))
        assertTrue("预填内容同时进地址框，便于直接推送", html.contains("value=\"https://dav.jianguoyun.com/dav/|||iDuanJu\""))
    }

    @Test
    fun pagePrefill_isHtmlEscaped() {
        val html = body(server.route(req("GET", "/qr", mapOf("token" to token, "prefill" to "\"><script>alert(1)</script>"))))
        assertTrue("预填不得闭合属性", !html.contains("value=\"\"><script>"))
        assertTrue("预填必须转义", html.contains("&quot;&gt;&lt;script&gt;"))
    }

    @Test
    fun customTitleHintAndPlaceholder_usedInPage() {
        val s = QrImportServer(token = token, title = "WebDAV 配置", hint = "按「服务器地址|账号|密码|远程目录」填写", textPlaceholder = "服务器地址|账号|密码|远程目录", rows = 4)
        val html = body(s.route(req("GET", "/qr", mapOf("token" to token))))
        assertTrue(html.contains("WebDAV 配置"))
        assertTrue(html.contains("服务器地址|账号|密码|远程目录"))
        assertTrue(html.contains("rows=\"4\""))
        assertTrue(html.contains("按「服务器地址|账号|密码|远程目录」填写"))
    }

    @Test
    fun webdavPipePayload_enqueuedVerbatim() {
        // 手机页把预填内容原样提交，电视端按 | 切分；这里确认服务端不加工内容。
        server.route(req("POST", "/qr/push", mapOf("token" to token, "text" to "https://dav.jianguoyun.com/dav/|me@example.com|app-pass|iDuanJu")))
        assertEquals("https://dav.jianguoyun.com/dav/|me@example.com|app-pass|iDuanJu", server.pushes.tryReceive().getOrNull())
    }
}
