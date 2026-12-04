package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 片源插件账号契约（参考手机版扫码登录）：
 * - core 必须支持 loginUrl / cookieShare / Cookie 持久化 / cookie.get|set；
 * - PluginStore 必须能静态判断能力并导入/清除 Cookie；
 * - PluginAccountManager 必须实现 authQrStart/authQrPoll/account* 与云端历史/收藏合并；
 * - 电视端入口不得破坏既有焦点：账号组是整行可聚焦 LinkRow，登录对话框只在自身串联焦点。
 */
class TvPluginAccountContractTest {
    private val manifest = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/plugin/PluginManifest.kt")
    private val host = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/plugin/PluginHost.kt")
    private val video = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/plugin/PluginVideo.kt")
    private val store = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginStore.kt")
    private val account = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginAccountManager.kt")
    private val login = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginLoginDialog.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt").replace("\r\n", "\n")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val library = TvRepo.read("android/app/src/main/java/app/iduanju/data/LibraryStore.kt")
    private val player = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")

    @Test
    fun coreSupportsLoginCookies() {
        assertTrue(manifest.contains("data class CookieShareRule"))
        assertTrue(manifest.contains("val loginUrl: String? = null"))
        assertTrue(manifest.contains("val cookieShare: List<CookieShareRule> = emptyList()"))
        assertTrue(host.contains("private val cookiesFile = File(dir, \"cookies.json\")"))
        assertTrue(host.contains("fun loadPersistedCookies()"))
        assertTrue(host.contains("fun exportCookiesJson()"))
        assertTrue(host.contains("\"cookie.get\" -> out(cookieGet(a))"))
        assertTrue(host.contains("\"cookie.set\" -> { cookieSet(a); null }"))
        assertTrue(host.contains("if (manifest.cookieShare.isNotEmpty() && url.isHttps)"))
        assertTrue(video.contains("fun callRaw("))
    }

    @Test
    fun storeDetectsCapabilitiesWithoutQuickJs() {
        assertTrue(store.contains("fun manifest(id: String): PluginManifest?"))
        assertTrue(store.contains("fun hasCapability(id: String, cap: String): Boolean"))
        assertTrue(store.contains("\"authQrStart\", \"authQrPoll\""))
        assertTrue(store.contains("private fun detectCaps(id: String): Set<String>"))
        assertTrue(store.contains("fun importWebCookies("))
        assertTrue(store.contains("fun importManualCookies("))
        assertTrue(store.contains("fun clearCookies("))
    }

    @Test
    fun accountManagerImplementsQrAndCloudMerge() {
        assertTrue(account.contains("fun supportsQrLogin(pluginId: String)"))
        assertTrue(account.contains("callRaw(\"authQrStart\""))
        assertTrue(account.contains("callRaw(\"authQrPoll\""))
        assertTrue(account.contains("callRaw(\"accountProfile\""))
        assertTrue(account.contains("callRaw(\"accountHistory\""))
        assertTrue(account.contains("callRaw(\"accountFavorites\""))
        assertTrue(account.contains("\"accountReportProgress\"") && account.contains("callRaw("))
        assertTrue(account.contains("mergeCloudWatchHistory"))
        assertTrue(account.contains("mergeCloudFavorites"))
        assertTrue(account.contains("REPORT_THROTTLE_MS = 30_000L"))
        assertTrue(account.contains("PULL_THROTTLE_MS = 120_000L"))
        assertTrue(app.contains("val pluginAccounts: app.iduanju.plugin.PluginAccountManager by lazy"))
    }

    @Test
    fun profileEntryIsWholeRowFocusable() {
        assertTrue(profile.contains("item(\"accounts\", \"group\")"))
        assertTrue(profile.contains("PluginAccountsGroup("))
        assertTrue(profile.contains("GroupItem(\"片源账号（扫码登录）\""))
        assertTrue("账号行仍是整行可聚焦的 LinkRow", profile.contains("LinkRow(\n                p.name,"))
        assertTrue(profile.contains("PluginLoginDialog("))
        // TV 端账号组沿用订阅过滤，不显示小说 / 音乐 / 漫画插件。
        assertTrue(profile.contains("ia.plugins.loginPlugins()"))
        assertTrue(store.contains("!tvMode || subscriptionEntryVisible(it.type, it.name, it.id)"))
    }

    @Test
    fun loginDialogKeepsFocusInsideDialog() {
        assertTrue(login.contains("val isTv = LocalTvMode.current"))
        // 方向规则改由 GlassButton 的 focusUp/focusDown 参数承载（写在焦点节点内部）。
        assertTrue(login.contains("focusRequester(refreshFocus)"))
        assertTrue(login.contains("focusRequester(closeFocus)"))
        assertTrue(login.contains("focusUp = closeFocus.takeIf { isTv }"))
        assertTrue(login.contains("focusUp = refreshFocus.takeIf { isTv }"))
        assertTrue(login.contains("accounts.startQrLogin(pluginId)"))
        assertTrue(login.contains("accounts.pollQrLogin(session)"))
        assertTrue(login.contains("fun launchWebLogin()"))
        assertTrue(login.contains("if (webUrl != null && !isTv)"))
    }

    @Test
    fun playerReportsPluginProgressAndLibraryMergesCloud() {
        assertTrue(player.contains("PluginVideo.parseEp(ep.vid)"))
        assertTrue(player.contains("pluginAccounts.reportProgressAsync"))
        assertTrue(library.contains("fun mergeCloudWatchHistory("))
        assertTrue(library.contains("fun mergeCloudFavorites("))
        assertTrue(library.contains("fun flush()"))
        assertTrue(library.contains("fun reloadFromPrefs()"))
        assertTrue(library.contains("pluginAccounts.syncFavoriteAsync"))
    }
}
