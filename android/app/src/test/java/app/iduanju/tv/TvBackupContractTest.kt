package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数据备份与迁移契约（参考手机版 AppBackup）：
 * - 容器与手机版互通：`IDJB` + 0x01 + raw deflate，magic `idjbackup-v1`；
 * - 覆盖插件包（含 cookies）、TVBox、历史 / 收藏 / 采集站 / 订阅 / 账号；
 * - 电视端主入口是局域网扫码（手机上传即恢复 / 扫码下载），视频端也有文件导入导出；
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
    fun profileExposesBackupActions() {
        assertTrue(profile.contains("GroupItem(\"数据备份与迁移\")"))
        // 1.6.54：对齐手机版三行——WebDAV 多端同步 / 导出完整备份 / 从备份文件恢复；
        // 局域网导入导出不再是主入口（文件与 LocalServer 实现保留，供回归使用）。
        assertTrue(profile.contains("WebDAV 多端同步"))
        val webdavScreen = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/WebDAVSyncScreen.kt")
        assertTrue(webdavScreen.contains("SettingsPage(\"WebDAV 多端同步\""))
        assertTrue(webdavScreen.contains("sync.syncNow()"))
        assertTrue(webdavScreen.contains("sync.pushOnly()"))
        assertTrue(webdavScreen.contains("sync.pullOnly()"))
        assertTrue(webdavScreen.contains("sync.testConnection()"))
        val webdav = TvRepo.read("android/app/src/main/java/app/iduanju/data/WebDAVSync.kt")
        assertTrue(webdav.contains("const val SYNC_FILE_NAME = \"sync.idjbackup\""))
        assertTrue(webdav.contains("AppBackup.restore(ctx, remote.body)"))
        assertTrue(webdav.contains("If-Match"))
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        assertTrue("未配置时不得拉起 WebDAV 自动同步", app.contains("WebDAVSync.autoEnabled(this)"))
        assertTrue(app.contains("scheduleWebDavAutoSync()"))
        assertTrue(profile.contains("导出完整备份（.idjbackup）"))
        assertTrue(profile.contains("从备份文件恢复"))
        assertTrue(profile.contains("ActivityResultContracts.CreateDocument"))
        assertTrue(profile.contains("ActivityResultContracts.OpenDocument"))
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
