package app.iduanju.tv

import app.iduanju.core.tvbox.HttpIn
import app.iduanju.tvbox.QrInputServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * 通用「扫码填写」通道契约（第 2 批）：
 * - token 不对一律 404，不暴露服务存在；
 * - 密码字段手机页必须是 password 且不回填；
 * - 普通字段回填当前值，内容 HTML 转义；
 * - 推送原样入队，`submit=1` 表示「推送并提交」，空内容不入队。
 */
class TvQrInputContractTest {

    private val token = "test-token-0123"

    private fun server(
        isSecret: Boolean = false,
        multiline: Boolean = false,
        initial: () -> String = { "" },
    ) = QrInputServer(
        title = "服务器地址", hint = "同一 Wi-Fi", placeholder = "https://…",
        isSecret = isSecret, multiline = multiline, initialValueProvider = initial, token = token,
    )

    private fun req(method: String, path: String, query: Map<String, String>) =
        HttpIn(method, path, "", query, emptyMap(), ByteArray(0), InetAddress.getLoopbackAddress())

    private fun body(rep: app.iduanju.core.tvbox.ProxyReply) = rep.body.readBytes().toString(Charsets.UTF_8)

    @Test
    fun wrongToken_is404_andNothingEnqueued() {
        val s = server()
        assertEquals(404, s.route(req("GET", "/qr", mapOf("token" to "nope"))).code)
        assertEquals(404, s.route(req("POST", "/qr/push", mapOf("token" to "nope", "v" to "x"))).code)
        assertNull(s.pushes.tryReceive().getOrNull())
    }

    @Test
    fun page_isHtml_andCarriesTitleHintPlaceholder() {
        val page = server().route(req("GET", "/qr", mapOf("token" to token)))
        assertEquals(200, page.code)
        assertTrue(page.type.startsWith("text/html"))
        val html = body(page)
        assertTrue(html.contains("服务器地址"))
        assertTrue(html.contains("同一 Wi-Fi"))
        assertTrue(html.contains("https://…"))
    }

    @Test
    fun secretField_neverPrefilled_andUsesPasswordInput() {
        val html = body(server(isSecret = true, initial = { "app-password" })
            .route(req("GET", "/qr", mapOf("token" to token))))
        assertTrue("密码框必须是 password 类型", html.contains("type=\"password\""))
        assertFalse("密码不得回填到手机页", html.contains("app-password"))
    }

    @Test
    fun plainField_prefilled_andEscaped() {
        val html = body(server(initial = { "\"><script>alert(1)</script>" })
            .route(req("GET", "/qr", mapOf("token" to token))))
        assertFalse("预填不得闭合属性", html.contains("value=\"\"><script>"))
        assertTrue("预填必须转义", html.contains("&quot;&gt;&lt;script&gt;"))
    }

    @Test
    fun multiline_usesTextarea() {
        val html = body(server(multiline = true).route(req("GET", "/qr", mapOf("token" to token))))
        assertTrue(html.contains("<textarea"))
    }

    @Test
    fun push_enqueuesValue_withSubmitFlag() {
        val s = server()
        val rep = s.route(req("POST", "/qr/push", mapOf("token" to token, "v" to "https://dav.example/dav/", "submit" to "1")))
        assertEquals(200, rep.code)
        val (value, submit) = s.pushes.tryReceive().getOrNull() ?: error("未入队")
        assertEquals("https://dav.example/dav/", value)
        assertTrue("submit=1 必须标记为推送即提交", submit)
    }

    @Test
    fun push_acceptsTextAndUrlAliases_withoutSubmitFlag() {
        val s = server()
        s.route(req("POST", "/qr/push", mapOf("token" to token, "text" to "me@example.com")))
        assertEquals("me@example.com" to false, s.pushes.tryReceive().getOrNull())
        s.route(req("POST", "/qr/push", mapOf("token" to token, "url" to "https://a/b")))
        assertEquals("https://a/b" to false, s.pushes.tryReceive().getOrNull())
    }

    @Test
    fun emptyPush_notEnqueued() {
        val s = server()
        assertEquals(200, s.route(req("POST", "/qr/push", mapOf("token" to token, "v" to "   "))).code)
        assertNull(s.pushes.tryReceive().getOrNull())
    }

    @Test
    fun unknownPath_is404() {
        assertEquals(404, server().route(req("GET", "/other", mapOf("token" to token))).code)
    }
}
