package app.iduanju.tv

import app.iduanju.core.tvbox.HttpIn
import app.iduanju.core.tvbox.QrImportServer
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
}
