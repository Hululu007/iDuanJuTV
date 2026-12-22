package app.iduanju.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.tvbox.QrImportDialog
import app.iduanju.tvbox.QrImportServer
import app.iduanju.ui.components.*
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 扫码页预填：`地址|账号|密码|目录`；[onlyTail] 为真时省略地址（坚果云地址固定写死）。
 * 内容随推送更新，电视端不需要键盘，手机端只需补空位。
 */
private fun webdavPrefill(sync: app.iduanju.data.WebDAVSync, onlyTail: Boolean): String {
    val tail = "|" + sync.username + "|" + sync.password + "|" + sync.remoteFolder.ifBlank { "iDuanJu" }
    return if (onlyTail) tail else sync.serverURL + tail
}

/** 我的 → 数据备份与迁移 → WebDAV 多端同步（与手机版同布局、同流程）。 */
@Composable
fun WebDAVSyncScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val sync = IdjApp.instance.webdav
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    // 返回键和服务器配置必须使用不同请求器；同一个 FocusRequester 绑定两个节点会导致请求目标不确定。
    val serverFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val folderFocus = remember { FocusRequester() }
    val autoSyncFocus = remember { FocusRequester() }
    val syncNowFocus = remember { FocusRequester() }
    val testFocus = remember { FocusRequester() }
    val pushFocus = remember { FocusRequester() }
    val pullFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    // 部分盒子没有正确上报 uiMode/LEANBACK，但会报告 DPAD 导航；仅在 WebDAV 页面局部补齐判定。
    val remoteWebDav = LocalTvMode.current ||
        configuration.navigation == Configuration.NAVIGATION_DPAD ||
        isTelevision(context)
    // TV：WebDAV 四项配置改走局域网扫码导入（与 TVBox 配置 / idj1 订阅导入同一套 QrImportServer）。
    var qr by remember { mutableStateOf<QrImportServer?>(null) }
    // 扫码页预填内容：快捷填充行先写入地址，手机只需补账号 / 密码。
    var qrPrefill by remember { mutableStateOf("") }
    // TV 次要动作带：0 = 测试并保存，1 = 仅上传，2 = 仅拉取。
    var tvSecondaryIndex by remember { mutableIntStateOf(0) }
    // 第 3 批 P1：焦点落点不再靠固定延时盲请求——等节点真正挂载再请求，并记住上次落点。
    val landing = rememberTvFocusLanding("webdav")
    fun openQr(title: String, hint: String, prefill: String) {
        qrPrefill = prefill
        qr = QrImportServer(
            title = title,
            hint = hint,
            textPlaceholder = "服务器地址|账号|密码|远程目录",
            rows = 4,
        )
    }
    // 首次进入、扫码取消或手机推送自动关闭后，焦点都回到服务器配置入口（优先回到上次落点）。
    // key 带上 qr 状态：扫码关闭后重新触发一次落点，而不是依赖固定延时。
    androidx.compose.runtime.LaunchedEffect(remoteWebDav, qr) {
        if (!remoteWebDav || qr != null) return@LaunchedEffect
        landing.land(
            listOf(
                "webdav:server" to serverFocus,
                "webdav:auto" to autoSyncFocus,
                "webdav:syncNow" to syncNowFocus,
            ),
        )
    }

    fun runAction(work: suspend () -> String) {
        scope.launch {
            runCatching { work() }
                .onSuccess { msg ->
                    message = msg
                    isError = false
                    GlassToast.show(msg, long = true)
                }
                .onFailure { e ->
                    val err = e.message ?: "同步失败"
                    message = err
                    isError = true
                    GlassToast.show(err, long = true)
                }
        }
    }

    val statusDetail = remember(sync.busy, sync.lastStatus, sync.lastSyncAt) {
        when {
            sync.busy != null -> sync.busy!!
            sync.lastStatus != null -> {
                val at = sync.lastSyncAt
                if (at > 0L) {
                    val fmt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(at))
                    "${sync.lastStatus} · $fmt"
                } else sync.lastStatus!!
            }
            else -> "与手机版多端互通：同步播放进度、收藏、插件、订阅、TVBox 配置与账号资料。"
        }
    }

    // WebDAV 局部启用遥控模式，不改变应用其他页面的焦点行为。
    CompositionLocalProvider(LocalTvMode provides remoteWebDav) {
    SettingsPage("WebDAV 多端同步", onBack, tvInitialFocus = if (remoteWebDav) serverFocus else null,
        tvInitialFocusKey = if (remoteWebDav) "webdav:server" else null) {
        Row(
            Modifier.fillMaxWidth().dsCard(20.dp).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconWell(if (sync.isConfigured) Icons.Outlined.CloudUpload else Icons.Outlined.CloudOff, 46.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    if (sync.isConfigured) "多端智能合并同步" else "尚未配置 WebDAV",
                    color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
                Text(
                    statusDetail,
                    color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Group(
            "服务器配置",
            footer = "密码经系统密钥库加密保存在本机，不会写入导出的备份文件。坚果云请前往网页版「安全选项」生成应用专用密码。",
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (remoteWebDav) {
                    // TV 无软键盘：四个输入框合并为一行扫码导入，焦点链 serverFocus → autoSyncFocus 保持连续。
                    LinkRow(
                        "扫码填写服务器配置",
                        Icons.Outlined.QrCodeScanner,
                        sub = "地址 | 账号 | 密码 | 远程目录，一次推送四项",
                        trailing = if (sync.isConfigured) "已配置" else null,
                        focusRequester = serverFocus,
                        focusDown = autoSyncFocus,
                        anchorKey = "webdav:server",
                    ) {
                        openQr(
                            "WebDAV 配置",
                            "按「服务器地址|账号|密码|远程目录」填写，例如 https://dav.jianguoyun.com/dav/|邮箱|应用密码|iDuanJu；推送后电视自动保存，无需再按确认。",
                            if (sync.serverURL.isBlank()) "|||" else webdavPrefill(sync, false),
                        )
                    }
                    if (sync.isConfigured) {
                        RowDivider()
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("当前配置", color = c.secondary, fontSize = 13.sp)
                            Text(sync.serverURL, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(if (sync.username.isBlank()) "账号未填" else sync.username)
                                    append(" · 目录 ")
                                    append(sync.remoteFolder.ifBlank { "iDuanJu" })
                                },
                                color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    GlassTextField(
                        fieldModifier = Modifier.focusRequester(serverFocus).focusProperties { down = usernameFocus },
                        value = sync.serverURL,
                        onValueChange = { sync.serverURL = it },
                        placeholder = "服务器地址，如 https://dav.jianguoyun.com/dav/",
                        icon = Icons.Outlined.Link,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    GlassTextField(
                        fieldModifier = Modifier.focusRequester(usernameFocus).focusProperties { up = serverFocus; down = passwordFocus },
                        value = sync.username,
                        onValueChange = { sync.username = it },
                        placeholder = "账号 / 邮箱",
                        icon = Icons.Outlined.Person,
                    )
                    GlassTextField(
                        fieldModifier = Modifier.focusRequester(passwordFocus).focusProperties { up = usernameFocus; down = folderFocus },
                        value = sync.password,
                        onValueChange = { sync.password = it },
                        placeholder = "应用密码",
                        icon = Icons.Outlined.Key,
                        secure = true,
                    )
                    GlassTextField(
                        fieldModifier = Modifier.focusRequester(folderFocus).focusProperties { up = passwordFocus; down = autoSyncFocus },
                        value = sync.remoteFolder,
                        onValueChange = { sync.remoteFolder = it },
                        placeholder = "远程目录（默认 iDuanJu）",
                        icon = Icons.Outlined.Folder,
                    )
                }
            }
            RowDivider()
            SwitchRow(
                title = "自动多端同步",
                icon = Icons.Outlined.Sync,
                sub = "启动与切到后台时自动双向合并进度和插件",
                on = sync.autoSync,
                focusRequester = autoSyncFocus,
                focusUp = if (remoteWebDav) serverFocus else folderFocus,
                focusDown = syncNowFocus,
                anchorKey = "webdav:auto",
                onChange = { on ->
                    sync.autoSync = on
                    sync.saveConfig()
                },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(
                text = sync.busy ?: "立即双向同步（推荐）",
                tone = ButtonTone.Primary,
                size = ButtonSize.Large,
                icon = Icons.Outlined.Sync,
                enabled = sync.busy == null,
                loading = sync.busy != null,
                modifier = Modifier.fillMaxWidth(),
                anchorKey = "webdav:syncNow",
                focusRequester = syncNowFocus,
                focusUp = autoSyncFocus,
                focusDown = testFocus,
            ) { runAction { sync.syncNow() } }

            // TV：三个次要动作合成一条横向焦点带（与底部播放菜单同一做法）——整条只有一个焦点目标，
            // 左右键在组内移动、上下键回「立即同步」/ 去「清除配置」，不会掉进按钮内部或丢焦。
            if (remoteWebDav) {
                // 注意：tvFocusHighlight 会自带 focusTarget，必须放在 focusRequester/focusProperties 之后，
                // 否则焦点规则会落到高亮节点上而不是真正的可聚焦节点。
                Row(
                    Modifier.fillMaxWidth()
                        .focusRequester(testFocus)
                        .focusProperties { up = syncNowFocus; down = if (sync.isConfigured) clearFocus else testFocus }
                        .clip(RoundedCornerShape(16.dp))
                        .tvFocusHighlight(radius = 16.dp)
                        .onFocusChanged { f -> if (f.hasFocus && tvSecondaryIndex !in 0..2) tvSecondaryIndex = 0 }
                        .onPreviewKeyEvent { e ->
                            if (sync.busy != null) return@onPreviewKeyEvent false
                            when (e.nativeKeyEvent.keyCode) {
                                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    tvSecondaryIndex = (tvSecondaryIndex - 1).coerceAtLeast(0); true
                                }
                                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    tvSecondaryIndex = (tvSecondaryIndex + 1).coerceAtMost(2); true
                                }
                                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                                    when (tvSecondaryIndex) {
                                        0 -> runAction { sync.testConnection() }
                                        1 -> runAction { sync.pushOnly() }
                                        else -> runAction { sync.pullOnly() }
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        .focusable()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("测试并保存", "仅上传", "仅拉取").forEachIndexed { i, label ->
                            val picked = tvSecondaryIndex == i
                            GlassButton(
                                text = label,
                                tone = if (picked) ButtonTone.Tinted else ButtonTone.Glass,
                                size = ButtonSize.Regular,
                                enabled = sync.busy == null,
                                modifier = Modifier.weight(1f),
                                // 焦点只在整条带上；子按钮不参与焦点导航，避免二次焦点域。
                                focusableInTv = false,
                            ) {
                                // 触摸 / 鼠标点选也走同一条动作，遥控确认键由上面的预览键处理。
                                tvSecondaryIndex = i
                                runAction {
                                    when (i) { 0 -> sync.testConnection(); 1 -> sync.pushOnly(); else -> sync.pullOnly() }
                                }
                            }
                    }
                }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(
                    text = "测试并保存",
                    tone = ButtonTone.Glass,
                    size = ButtonSize.Regular,
                    enabled = sync.busy == null,
                    modifier = Modifier.weight(1f),
                    focusRequester = testFocus,
                    focusUp = syncNowFocus,
                    focusRight = pushFocus,
                ) { runAction { sync.testConnection() } }
                GlassButton(
                    text = "仅上传",
                    tone = ButtonTone.Glass,
                    size = ButtonSize.Regular,
                    enabled = sync.busy == null,
                    modifier = Modifier.weight(1f),
                    focusRequester = pushFocus,
                    focusUp = syncNowFocus,
                    focusLeft = testFocus,
                    focusRight = pullFocus,
                ) { runAction { sync.pushOnly() } }
                GlassButton(
                    text = "仅拉取",
                    tone = ButtonTone.Glass,
                    size = ButtonSize.Regular,
                    enabled = sync.busy == null,
                    modifier = Modifier.weight(1f),
                    focusRequester = pullFocus,
                    focusUp = syncNowFocus,
                    focusLeft = pushFocus,
                ) { runAction { sync.pullOnly() } }
            }
        }

        Note(message, error = isError)

        if (sync.isConfigured) {
            Group("管理") {
                LinkRow("清除 WebDAV 配置", Icons.Outlined.Delete, tint = c.danger, focusRequester = clearFocus, focusUp = if (remoteWebDav) testFocus else pullFocus) {
                    confirmClear = true
                }
            }
        }
    }

    if (confirmClear) {
        GlassConfirm(
            onDismissRequest = { confirmClear = false },
            title = "清除 WebDAV 配置？",
            message = "仅清除本机保存的服务器信息与密码，不会删除云端已同步文件。",
            confirmText = "清除配置",
            destructive = true,
            onConfirm = {
                sync.clearConfig()
                confirmClear = false
                message = "已清除 WebDAV 配置"
                isError = false
                GlassToast.show(message!!)
            },
        )
    }

    // TV 扫码导入：手机推送后立即写入并保存，自动关闭扫码窗口，电视端无需再确认。
    qr?.let { server ->
        var notice by remember(server) { mutableStateOf<Pair<String, Boolean>?>(null) }
        QrImportDialog(
            server = server,
            notice = notice,
            prefill = qrPrefill,
            onPush = { raw ->
                val parts = raw.split('|').map { it.trim() }
                if (parts.size >= 3 && parts[0].isNotBlank() && parts[1].isNotBlank() && parts[2].isNotBlank()) {
                    sync.serverURL = parts[0]
                    sync.username = parts[1]
                    sync.password = parts[2]
                    if (parts.size >= 4 && parts[3].isNotBlank()) sync.remoteFolder = parts[3]
                    sync.saveConfig()
                    message = "已导入 WebDAV 配置，可直接「测试并保存」或「立即双向同步」"
                    isError = false
                    GlassToast.show(message!!, long = true)
                    qr = null
                } else {
                    // 格式不对不关窗，手机页可直接重推，避免电视端来回操作。
                    notice = "格式需为：服务器地址|账号|密码|远程目录" to true
                }
            },
            onDismiss = { qr = null },
        )
    }
    }
}
