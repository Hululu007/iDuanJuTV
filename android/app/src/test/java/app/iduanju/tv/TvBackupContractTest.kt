package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数据备份与迁移契约（参考手机版 AppBackup）：
 * - 容器与手机版互通：`IDJB` + 0x01 + raw deflate，magic `idjbackup-v1`；
 * - 覆盖插件包（含 cookies）、TVBox、历史 / 收藏 / 采集站 / 订阅 / 账号；
 * - 用户界面只保留 WebDAV 多端同步；底层备份容器继续作为 WebDAV 载荷；
 * - 恢复合并后必须刷新内存态，不要求重启。
 */
class TvBackupContractTest {
    private val backup = TvRepo.read("android/app/src/main/java/app/iduanju/data/AppBackup.kt")
    private val transfer = TvRepo.read("android/app/src/main/java/app/iduanju/data/BackupTransfer.kt")
    private val dialog = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/BackupTransferDialog.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")
    private val store = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginStore.kt")
    private val tvbox = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxStore.kt")
    private val cms = TvRepo.read("android/app/src/main/java/app/iduanju/data/CMSStore.kt")

    @Test
    fun containerMatchesMobileFormat() {
        assertTrue(backup.contains("byteArrayOf(0x49, 0x44, 0x4A, 0x42, 0x01)"))
        assertTrue(backup.contains("const val MAGIC = \"idjbackup-v1\""))
        assertTrue(backup.contains("Deflater(Deflater.DEFAULT_COMPRESSION, true)"))
        assertTrue(backup.contains("Inflater(nowrap)"))
        assertTrue(backup.contains("const val FILE_EXTENSION = \"idjbackup\""))
        assertTrue(backup.contains("\"i短剧备份-\" + SimpleDateFormat"))
    }

    @Test
    fun backupCoversPluginsTvboxAndPortableData() {
        assertTrue(backup.contains("pluginFiles"))
        assertTrue(backup.contains("\"bundle.idjplugin\""))
        assertTrue(backup.contains("\"cookies.json\""))
        assertTrue(backup.contains("tvboxFiles"))
        assertTrue(backup.contains("\"tvbox_store_v2.json\""))
        assertTrue(backup.contains("pluginBundles"))
        assertTrue(backup.contains("pluginSubscriptions"))
        assertTrue(backup.contains("cmsSites"))
        assertTrue(backup.contains("pluginAccounts"))
        assertTrue(backup.contains("pluginAccounts.mergePortableProfiles"))
        assertTrue(backup.contains("mergeCloudWatchHistory"))
        assertTrue(backup.contains("mergeCloudFavorites"))
        assertTrue(store.contains("fun mergeSubscriptions("))
        assertTrue(store.contains("fun reindexFromDisk("))
        assertTrue(tvbox.contains("suspend fun flushForBackup()"))
        assertTrue(tvbox.contains("suspend fun reloadForBackup()"))
        assertTrue(cms.contains("fun mergeSites("))
    }

    @Test
    fun restoreRefreshesLiveState() {
        assertTrue(backup.contains("app.library.reloadFromPrefs()"))
        assertTrue(backup.contains("app.plugins.reloadFromDisk()"))
        assertTrue(backup.contains("app.tvboxOrNull?.reloadForBackup()"))
        assertTrue(backup.contains("RestoreSummary(plugins, cmsSites, favorites, history, tvboxRepos)"))
    }

    @Test
    fun lanTransferIsTokenScopedAndStopsOnClose() {
        assertTrue(transfer.contains("private val token: String = newToken()"))
        assertTrue(transfer.contains("if (!ok) return ProxyReply.text(\"not found\", 404)"))
        assertTrue(transfer.contains("\"/backup/upload\""))
        assertTrue(transfer.contains("AppBackup.isBackupData(body)"))
        assertTrue(transfer.contains("uploads.trySend(body)"))
        assertTrue(dialog.contains("s.stop()"))
        assertTrue(dialog.contains("server?.stop()"))
        assertTrue(dialog.contains("AppBackup.restore(ctx, bytes).toastText"))
        assertTrue("上传成功后自动关闭（推送即执行）", dialog.contains("onResult(text)") && dialog.contains("onDismiss()"))
    }

    @Test
    fun profileExposesOnlyWebDavSync() {
        assertTrue(profile.contains("GroupItem(\"数据备份与迁移\")"))
        assertTrue(profile.contains("WebDAV 多端同步"))
        assertTrue(!profile.contains("导出完整备份（.idjbackup）"))
        assertTrue(!profile.contains("从备份文件恢复"))
        assertTrue(!profile.contains("ActivityResultContracts.CreateDocument"))
        assertTrue(!profile.contains("ActivityResultContracts.OpenDocument"))
        val webdavScreen = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/WebDAVSyncScreen.kt")
        assertTrue(webdavScreen.contains("SettingsPage(\"WebDAV 多端同步\""))
        assertTrue(webdavScreen.contains("sync.syncNow()"))
        assertTrue(webdavScreen.contains("sync.pushOnly()"))
        assertTrue(webdavScreen.contains("sync.pullOnly()"))
        assertTrue(webdavScreen.contains("sync.testConnection()"))
        assertTrue(webdavScreen.contains("focusRequester(serverFocus)"))
        // TV：地址 / 账号 / 密码 / 目录四项改走扫码导入，扫码行必须进焦点链且推送后自动关闭。
        assertTrue(webdavScreen.contains("扫码填写服务器配置"))
        // 遥控版只保留一个服务器配置入口，不再显示快捷服务，减少焦点节点和分支。
        assertTrue(!webdavScreen.contains("常用服务快捷填充"))
        assertTrue(!webdavScreen.contains("坚果云 WebDAV"))
        assertTrue(!webdavScreen.contains("Alist / OpenList / NAS"))
        assertTrue(webdavScreen.contains("qr = QrImportServer(") || webdavScreen.contains("qr = QrImportServer(\r\n"))
        assertTrue(webdavScreen.contains("\"WebDAV "))
        assertTrue(webdavScreen.contains("prefill = qrPrefill"))
        assertTrue(webdavScreen.contains("qr = null"))
        assertTrue("返回键与服务器配置不能共用请求器", webdavScreen.contains("tvBackFocus = backFocus") && webdavScreen.contains("tvBackDown = serverFocus"))
        assertTrue("部分盒子按 DPAD 导航局部识别", webdavScreen.contains("configuration.navigation == Configuration.NAVIGATION_DPAD"))
        assertTrue("扫码窗口关闭后恢复服务器配置焦点", webdavScreen.contains("LaunchedEffect(remoteWebDav, qr)"))
        assertTrue("未配置时底部焦点不得指向未组合的 pullFocus", webdavScreen.contains("down = if (sync.isConfigured) clearFocus else testFocus"))
        assertTrue(webdavScreen.contains("focusRequester = clearFocus"))
        // 立即同步按钮改用组件参数传焦点（GlassButton(focusRequester = …)），不再把规则写在控件外。
        assertTrue(webdavScreen.contains("focusRequester = syncNowFocus"))
        val webdav = TvRepo.read("android/app/src/main/java/app/iduanju/data/WebDAVSync.kt")
        assertTrue(webdav.contains("const val SYNC_FILE_NAME = \"sync.idjbackup\""))
        assertTrue(webdav.contains("AppBackup.restore(ctx, remote.body)"))
        assertTrue(webdav.contains("If-Match"))
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        assertTrue("未配置时不得拉起 WebDAV 自动同步", app.contains("WebDAVSync.autoEnabled(this)"))
        assertTrue(app.contains("scheduleWebDavAutoSync()"))
    }

    @Test
    fun backupFileNameUsesTimestamp() {
        assertTrue(backup.contains("fun defaultFileName(): String ="))
        assertTrue(backup.contains("\"i短剧备份-\" + SimpleDateFormat(\"yyyyMMdd-HHmm\""))
        assertTrue(backup.contains("+ \".\" + FILE_EXTENSION"))
    }

    @Test
    fun favoritesKeepLocalTimestampAndLanExportAutoCloses() {
        // 收藏必须带真实时间戳，否则恢复时会被本机旧记录压制。
        assertTrue(backup.contains(".put(\"updatedAtMs\", f.at)"))
        assertTrue(!backup.contains(".put(\"updatedAtMs\", 0L)"))
        // 手机下载完成（流关闭）后电视窗口自动关闭。
        assertTrue(transfer.contains("val downloads = Channel<Unit>(capacity = 1)"))
        assertTrue(transfer.contains("signalOnClose("))
        assertTrue(dialog.contains("for (unused in s.downloads)"))
    }
}
