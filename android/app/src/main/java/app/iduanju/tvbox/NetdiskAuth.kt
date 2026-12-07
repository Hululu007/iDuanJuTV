package app.iduanju.tvbox

import android.webkit.CookieManager

/**
 * 网盘分享页登录闸门。
 *
 * TVBox 的「网盘」站点给到的播放地址往往是 pan.quark.cn / pan.baidu.com / 115 / 123pan 这类分享页：
 * 页面本身要先扫码登录才会下发真实播放地址。以前这种情况直接把分享页丢给隐藏 WebView 嗅探，
 * 低端盒子上要么拿不到地址，要么在 WebView 初始化/重页面加载时把进程拖死。
 *
 * 这里只做三件事，全部是纯判断与 Cookie 读写，不碰 UI、不碰焦点：
 * 1. 识别网盘域名；
 * 2. 判断该域名是否已有登录 Cookie（CookieManager 是全局持久化存储，扫码一次后续启动仍有效）；
 * 3. 登录完成后把 Cookie 回填到 CookieManager，并 flush 落盘。
 */
object NetdiskAuth {
    /** 需要扫码登录的网盘分享页域名（覆盖夸克/百度/115/123/阿里/天翼/移动）。 */
    private val DISKS = listOf(
        "pan.quark.cn",
        "pan.baidu.com",
        "yun.baidu.com",
        "115.com",
        "115cdn.com",
        "anxia.com",
        "123pan.com",
        "123684.com",
        "123865.com",
        "123912.com",
        "pan.123pan.cn",
        "aliyundrive.com",
        "alipan.com",
        "cloud.189.cn",
        "caiyun.139.com",
        "yun.139.com",
    )

    fun isNetdisk(url: String): Boolean {
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()?.lowercase() ?: return false
        return DISKS.any { host == it || host.endsWith("." + it) }
    }

    /** 该地址是否已经拿到登录态；共享页未登录时通常只有少量匿名 Cookie，因此按内容判断。 */
    fun hasSession(url: String): Boolean {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
        if (cookie.isBlank()) return false
        // 只认明确的登录态 Cookie 名，避免把匿名访问 Cookie 当成已登录而跳过扫码。
        val legacy = listOf(
            "BDUSS", "STOKEN", "PANWEB", "BDCLND",          // 百度
            "UID", "CID", "KID", "SEID", "ndus",            // 115
            "__pus", "__puus", "__kp",                      // 夸克 / UC
            "usign", "access_token", "refresh_token",       // 123 / 阿里
            "passport", "SEED", "pus",
        )
        return cookie.split(';').any { part ->
            val name = part.substringBefore('=').trim()
            legacy.any { it.equals(name, true) }
        }
    }

    /** 扫码返回的整串 Cookie 回填到对应站点，并立即落盘，保证下次启动仍然有效。 */
    fun store(url: String, rawCookies: String) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        rawCookies.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
            runCatching { cm.setCookie(url, pair) }
        }
        runCatching { cm.flush() }
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }
}
