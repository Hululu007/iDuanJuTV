package app.iduanju.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.data.AppBackup
import app.iduanju.data.BackupTransfer
import app.iduanju.data.HongguoWebAccount
import app.iduanju.data.WatchProgress
import app.iduanju.plugin.PluginAccountManager
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.*
import app.iduanju.ui.home.rootBottomInset
import app.iduanju.ui.theme.IdjDarkColors
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private class FavoriteItem(val sid: String, val title: String, val cover: String)

/**
 * iOS ProfileView: 我的 · 红果账号 · 继续观看 · 我的收藏, then grouped link rows —
 * (观看历史 / 剧星榜 / 我的收藏) (Telegram 频道 / 漫画 / 下载管理) (片源管理 / 插件 / 开源许可) (maintenance), footer.
 * Settings live on their own pages (片源管理, 插件) instead of being laid out inline.
 */
@Composable
fun ProfileScreen(onOpenDetail: (String) -> Unit = {}) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val lib = ia.library
    val go = LocalNavigate.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    // TV 硬规定：仅以 LocalTvMode 门控；手机/平板行为不变。
    val isTv = LocalTvMode.current
    // TV：页面左右 gutter 24dp（10-foot）；手机保持 16dp。
    val padH = if (isTv) 24.dp else 16.dp
    var message by remember { mutableStateOf<String?>(null) }
    var loginPluginId by remember { mutableStateOf<String?>(null) }
    var confirmLogoutPlugin by remember { mutableStateOf<Pair<String, String>?>(null) }
    var backupMode by remember { mutableStateOf<BackupTransfer.Mode?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    // Most rows sit far above the footer that shows the outcome, so it is also announced as a toast.
    val notify: (String) -> Unit = { message = it; GlassToast.show(it) }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) { AppBackup.createBackupData(ctx) }
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入目标文件")
                }
                "已导出完整备份（${maxOf(1, bytes.size / 1024)} KB）"
            }.onSuccess(notify).onFailure { notify("备份导出失败：${it.message ?: "未知错误"}") }
            backupBusy = false
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取备份文件")
                }
                withContext(Dispatchers.IO) { AppBackup.restore(ctx, bytes).toastText }
            }.onSuccess(notify).onFailure { notify("恢复失败：${it.message ?: "文件无效"}") }
            backupBusy = false
        }
    }

    val loginPlugins by remember {
        derivedStateOf { ia.plugins.loginPlugins().filter { !it.adult || ia.cms.adultUnlocked } }
    }
    LaunchedEffect(loginPlugins.map { it.id }) {
        for (p in loginPlugins) {
            if (ia.pluginAccounts.isLoggedIn(p.id)) ia.pluginAccounts.refreshProfile(p.id, pullAfter = false)
        }
    }

    val watching by remember { derivedStateOf { lib.continueWatching.take(10) } }
    val favorites by remember {
        derivedStateOf { lib.favorites.entries.sortedByDescending { it.value.third }.take(6).map { FavoriteItem(it.key, it.value.first, it.value.second) } }
    }
    val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    val cols = LocalLayoutMetrics.current.posterCols
    // TV：首焦点落在「插件」行。此前该行在 LazyColumn 第二屏，未组合的 item 不参与焦点搜索，
    // 遥控器无法把焦点移进插件管理（也就没法关掉各站点的 idj1 插件）。
    val tvFirstFocus = remember { FocusRequester() }
    var tvPluginFocused by remember { mutableStateOf(false) }
    LaunchedEffect(isTv) {
        if (!isTv) return@LaunchedEffect
        // 页面切换动画可能覆盖一次性的 focus 请求；短暂重试，命中后立即停止。
        repeat(8) {
            kotlinx.coroutines.delay(120)
            if (tvPluginFocused) return@LaunchedEffect
            runCatching { tvFirstFocus.requestFocus() }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(c.bg).statusBarsPadding(),
        contentPadding = PaddingValues(top = 12.dp, bottom = rootBottomInset() + 12.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item("title", "title") {
            Text("我的", color = c.text, fontWeight = FontWeight.Black, fontSize = 32.sp, modifier = Modifier.padding(horizontal = padH).semantics { heading() })
        }
        // TV：扩展与插件放在首屏，保证「插件」始终已组合、可聚焦。
        if (isTv) item("manage", "group") { ManageGroup(ia, go, tvFirstFocus) { tvPluginFocused = true } }
        if (loginPlugins.isNotEmpty()) item("accounts", "group") {
            PluginAccountsGroup(loginPlugins, ia.pluginAccounts,
                onLogin = { loginPluginId = it },
                onSync = { pid ->
                    scope.launch {
                        ia.pluginAccounts.syncAccount(pid, force = true)
                        notify(ia.pluginAccounts.lastSyncNote[pid] ?: "同步完成")
                    }
                },
                onLogout = { pid, name -> confirmLogoutPlugin = pid to name },
            )
        }
        if (watching.isNotEmpty()) item("watching", "shelf") { ContinueShelf(watching, onOpenDetail, { go("library/history") }) { lib.removeProgress(it) } }
        item("favorites", "header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.padding(horizontal = padH), verticalAlignment = Alignment.CenterVertically) {
                    Text("我的收藏", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                    Text("全部 ${lib.favorites.size}", color = c.secondary, fontSize = 15.sp, modifier = Modifier.pressClick { go("library/favorites") })
                }
                if (favorites.isEmpty()) Text("在播放页右侧点 ♥ 收藏", color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = padH))
                else Column(Modifier.padding(horizontal = padH), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    favorites.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { f -> CoverCell(f.title, f.cover, Modifier.weight(1f)) { onOpenDetail(f.sid) } }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        item("library", "group") {
            GroupItem {
                LinkRow("观看历史", ProfileIcons.history, trailing = lib.history.size.takeIf { it > 0 }?.toString()) { go("library/history") }
                RowDivider()
                LinkRow("我的收藏", ProfileIcons.heart, trailing = "${lib.favorites.size}") { go("library/favorites") }
            }
        }
        if (!isTv) item("manage", "group") { ManageGroup(ia, go, null) {} }
        item("backup", "group") {
            GroupItem("数据备份与迁移") {
                LinkRow("从手机导入（局域网）", ProfileIcons.download, sub = "手机扫码上传 .idjbackup，电视自动恢复") { backupMode = BackupTransfer.Mode.Import }
                RowDivider()
                LinkRow("导出到手机（局域网）", ProfileIcons.sync, sub = "手机扫码直接下载电视生成的备份") { backupMode = BackupTransfer.Mode.Export }
                RowDivider()
                LinkRow(if (backupBusy) "正在处理备份…" else "导出到文件（.idjbackup）", ProfileIcons.license,
                    sub = "插件、账号会话、TVBox 配置、历史与收藏") {
                    if (!backupBusy) exportBackupLauncher.launch(AppBackup.defaultFileName())
                }
                RowDivider()
                LinkRow("从备份文件恢复", ProfileIcons.reset, sub = "智能合并，本机更新的进度优先") {
                    if (!backupBusy) importBackupLauncher.launch(arrayOf("*/*"))
                }
            }
        }
        // TV 不需要「阅读与频道」块（硬规定：仅 LocalTvMode 门控，手机/平板不变）。
        if (!isTv) item("content", "group") {
            GroupItem("阅读与频道") {
                val tgCount = ia.tg.visible(ia.cms.adultUnlocked).size
                LinkRow("Telegram 频道", ProfileIcons.telegram, trailing = tgCount.takeIf { it > 0 }?.let { "$it 个" }) {
                    go(if (tgCount > 0) "home/channels" else "channels")
                }
                if (ia.manga.providers.isNotEmpty()) {
                    RowDivider()
                    LinkRow("漫画", ProfileIcons.manga, trailing = ia.manga.favorites.size.takeIf { it > 0 }?.let { "收藏 $it" }) { go("home/manga") }
                }
                RowDivider()
                LinkRow("下载管理", ProfileIcons.download, trailing = "暂未支持") { notify("Android 版暂不支持离线下载") }
            }
        }
        if (!isTv) item("look", "group") { GroupItem("外观") { AppearanceRows() } }
        item("about", "group") {
            GroupItem {
                LinkRow("开源许可", ProfileIcons.license) { go("licenses") }
                RowDivider()
                val up = ia.updater
                LinkRow("检查更新", ProfileIcons.update, trailing = if (up.checking) "检查中…" else up.currentVersion.joinToString(".")) {
                    scope.launch { up.manualCheck()?.let(notify) }
                }
            }
        }
        item("maintenance", "group") {
            GroupItem {
                ActRow("清空封面缓存", ProfileIcons.photos, scope, notify) {
                    coil.Coil.imageLoader(ctx).let { l -> l.memoryCache?.clear(); withContext(Dispatchers.IO) { l.diskCache?.clear() } }; "封面缓存已清空"
                }
                RowDivider()
                ActRow("清空播放缓存", ProfileIcons.trash, scope, notify) { withContext(Dispatchers.IO) { java.io.File(ctx.cacheDir, "hg-play").deleteRecursively() }; "播放缓存已清空" }
            }
        }
        item("footer", "footer") {
            Text(message ?: "本应用仅提供播放与阅读框架，不含任何内置片源；观看记录和收藏只保存在本机。\ni短剧 $ver",
                color = if (message != null) c.accent else c.secondary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = padH))
        }
    }

    loginPluginId?.let { pid ->
        PluginLoginDialog(
            pluginId = pid,
            onDismiss = { loginPluginId = null },
            onLoggedIn = { name -> notify("已登录：$name") },
        )
    }
    confirmLogoutPlugin?.let { (pid, pname) ->
        GlassConfirm(
            onDismissRequest = { confirmLogoutPlugin = null },
            title = "退出「$pname」账号？",
            message = "退出后将停止该插件的云端历史与收藏同步，本地记录不受影响。",
            confirmText = "退出", destructive = true,
            onConfirm = {
                confirmLogoutPlugin = null
                scope.launch {
                    ia.pluginAccounts.logout(pid)
                    notify("已退出「$pname」账号")
                }
            },
        )
    }
    backupMode?.let { mode ->
        BackupTransferDialog(mode, onDismiss = { backupMode = null }, onResult = notify)
    }
}

/** 已安装且声明 login 的片源插件：整行可聚焦，登录 / 退出都在这一行完成。 */
@Composable
private fun PluginAccountsGroup(
    plugins: List<PluginStore.Installed>,
    accounts: PluginAccountManager,
    onLogin: (String) -> Unit,
    onSync: (String) -> Unit,
    onLogout: (String, String) -> Unit,
) {
    val logged = plugins.filter { accounts.isLoggedIn(it.id) }
    GroupItem("片源账号（扫码登录）", footer = if (logged.isEmpty()) "登录后可同步该片源的云端观看历史与收藏。" else null) {
        plugins.forEachIndexed { i, p ->
            if (i > 0) RowDivider()
            val prof = accounts.profile(p.id)
            val note = accounts.lastSyncNote[p.id]
            LinkRow(
                p.name,
                ProfileIcons.key,
                trailing = if (prof != null) "退出" else "登录",
                sub = if (prof != null) (listOfNotNull(prof.nickname.takeIf { it.isNotBlank() }, prof.subtitle.takeIf { it.isNotBlank() }, note).joinToString(" · "))
                else "未登录 · 扫码登录以同步历史与收藏",
            ) {
                if (prof != null) onLogout(p.id, p.name) else onLogin(p.id)
            }
        }
        if (logged.isNotEmpty()) {
            RowDivider()
            LinkRow("立即同步云端历史与收藏", ProfileIcons.sync, sub = "已登录 ${logged.size} 个片源") {
                logged.forEach { onSync(it.id) }
            }
        }
    }
}

/** 「扩展与插件」组；TV 模式下整组放到首屏，焦点先落在「插件」。 */
@Composable
private fun ManageGroup(ia: IdjApp, go: (String) -> Unit, firstFocus: FocusRequester?, onPluginFocus: () -> Unit) {
    GroupItem("扩展与插件") {
        val adult = ia.cms.adultUnlocked
        val n = ia.plugins.plugins.count { !it.adult || adult } + ia.cms.sites.count { !it.adult || adult }
        LinkRow("插件", ProfileIcons.plugin, trailing = n.takeIf { it > 0 }?.let { "$it 个" },
            focusRequester = firstFocus, onTvFocus = onPluginFocus) { go("plugins") }
        RowDivider()
        LinkRow("TVBox 配置", ProfileIcons.sources, trailing = ia.tvbox.repos.size.takeIf { it > 0 }?.let { "$it 个" }) { go("tvbox/config") }
        RowDivider()
        LinkRow("片源管理", ProfileIcons.sources) { go("sources") }
    }
}

/** [Group] with the page gutter. */
@Composable
private fun GroupItem(title: String? = null, footer: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    // TV：与 SettingsKit 页边距一致（24dp）；手机保持 16dp。
    val isTv = LocalTvMode.current
    Box(Modifier.padding(horizontal = if (isTv) 24.dp else 16.dp)) { Group(title, footer, rows = rows) }
}

/** iOS `hongguoAccountCard`: scan-to-login, or the signed-in account with 退出. */
@Composable
private fun AccountCard(profile: HongguoWebAccount.Profile?, syncNote: String?, onLogin: () -> Unit, onLogout: () -> Unit) {
    val c = IdjThemeColors
    val isTv = LocalTvMode.current
    Row(
        Modifier.padding(horizontal = if (isTv) 24.dp else 16.dp).fillMaxWidth().dsCard(18.dp)
            .then(if (profile == null) Modifier.rowClick(onClick = onLogin) else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (profile == null) IconWell(Icons.Outlined.QrCodeScanner, 44.dp)
        else Box(Modifier.size(44.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            if (profile.avatarUrl.isNotEmpty()) AsyncImage(profile.avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(profile.nickname.take(1), color = c.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(profile?.nickname ?: "红果短剧扫码登录", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (profile == null) "扫码连接账号，同步短剧观看进度" else syncNote ?: "已连接红果短剧，观看进度自动同步",
                color = c.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (profile == null) GlassButton("去扫码", size = ButtonSize.Small, onClick = onLogin)
        else GlassButton("退出", tone = ButtonTone.Glass, size = ButtonSize.Small, onClick = onLogout)
    }
}

/** iOS `ContinueRow`: 112×150 covers with the resume label and progress on the poster; long press deletes the record. */
@Composable
private fun ContinueShelf(list: List<WatchProgress>, onOpen: (String) -> Unit, onAll: () -> Unit, onRemove: (String) -> Unit) {
    val c = IdjThemeColors
    // TV：10-foot gutter 24dp；手机保持 16dp。
    val isTv = LocalTvMode.current
    val padH = if (isTv) 24.dp else 16.dp
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(horizontal = padH), verticalAlignment = Alignment.CenterVertically) {
            Text("继续观看", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
            Text("全部", color = c.secondary, fontSize = 15.sp, modifier = Modifier.pressClick(onClick = onAll))
        }
        LazyRow(contentPadding = PaddingValues(horizontal = padH), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.seriesId }, contentType = { "watching" }) { p -> ContinueCover(p, onOpen, onRemove, Modifier.animateItem()) }
        }
    }
}

private val CoverScrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(0.7f))

@Composable
private fun ContinueCover(p: WatchProgress, onOpen: (String) -> Unit, onRemove: (String) -> Unit, modifier: Modifier) {
    val c = IdjThemeColors
    var menu by remember { mutableStateOf(false) }
    Box(modifier.width(112.dp)) {
        Column(Modifier.pressLongClick(label = "${p.title}，${p.resumeLabel}", longLabel = "删除观看记录", onLongClick = { menu = true }) { onOpen(p.seriesId) },
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(112.dp, 150.dp).clip(PosterShape).background(c.glass)) {
                AsyncImage(p.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().background(CoverScrim))
                // 电视遥控没有长按：海报右上角放一个可见的删除入口（手机端不渲染）。
                TvActionChip("删除观看记录", Icons.Outlined.Delete, Modifier.align(Alignment.TopEnd).padding(6.dp), tint = Color.White, size = 30.dp) { menu = true }
                Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(p.resumeLabel, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    GlassProgressBar({ p.fraction }, height = 3.dp, colors = IdjDarkColors)
                }
            }
            Text(p.title, color = c.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GlassMenu(menu, { menu = false }) {
            GlassMenuItem("删除观看记录", icon = Icons.Outlined.Delete, destructive = true) { menu = false; onRemove(p.seriesId) }
        }
    }
}

/** Plain library cell: 3:4 cover + one title line. */
@Composable
internal fun CoverCell(title: String, cover: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = IdjThemeColors
    Column(modifier.pressClick(0.97f, label = title, onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(PosterShape).background(c.glass)) {
            AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Text(title, color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 玻璃质感 + 通透度; its own scope so dragging the slider recomposes only these rows. */
@Composable
private fun AppearanceRows() {
    val c = IdjThemeColors
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("玻璃质感", color = c.text, fontSize = 16.sp)
        SegmentedTabs(GlassStyle.entries, GlassStylePref.style, { it.label }, { GlassStylePref.update(it) })
        if (GlassStylePref.style == GlassStyle.LIQUID) {
            val strength = GlassStylePref.strength
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("通透度", color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text("${(strength * 100).roundToInt()}%", color = c.secondary, fontSize = 13.sp)
            }
            GlassSlider(strength, { GlassStylePref.updateStrength(it) }, Modifier.testTag("profile.glass.strength"),
                label = "通透度", valueText = { "${(it * 100).roundToInt()}%" })
        }
    }
}

/** Maintenance row: runs [work] and reports its message in the footer. */
@Composable
private fun ActRow(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, scope: kotlinx.coroutines.CoroutineScope,
    onDone: (String) -> Unit, work: suspend () -> String) =
LinkRow(title, icon) { scope.launch { onDone(runCatching { work() }.getOrElse { it.message ?: "失败" }) } }
