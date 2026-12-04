package app.iduanju.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.iduanju.data.AppBackup
import app.iduanju.data.BackupTransfer
import app.iduanju.tvbox.QrCodeImage
import app.iduanju.ui.components.*
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 局域网备份对话框：电视显示二维码，手机扫码后上传 / 下载 `.idjbackup`。
 * 上传成功后自动恢复并关闭（与扫码导入「推送即执行」一致）。
 */
@Composable
fun BackupTransferDialog(
    mode: BackupTransfer.Mode,
    onDismiss: () -> Unit,
    onResult: (String) -> Unit,
) {
    val c = IdjThemeColors
    val ctx = LocalContext.current
    val isTv = LocalTvMode.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf<BackupTransfer?>(null) }
    var address by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(if (mode == BackupTransfer.Mode.Export) "正在生成备份…" else "正在启动局域网服务…") }
    var busy by remember { mutableStateOf(true) }
    val closeFocus = remember { FocusRequester() }

    // 电视：等对话框节点挂载后把焦点落在「关闭」，不触碰页面层焦点。
    LaunchedEffect(Unit) {
        if (!isTv) return@LaunchedEffect
        repeat(10) {
            delay(120)
            if (runCatching { closeFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    LaunchedEffect(mode) {
        val archive = if (mode == BackupTransfer.Mode.Export) {
            runCatching { withContext(Dispatchers.IO) { AppBackup.createBackupData(ctx) } }
                .onFailure { error = "生成备份失败：${it.message ?: "未知错误"}"; busy = false }
                .getOrNull()
        } else null
        if (mode == BackupTransfer.Mode.Export && archive == null) return@LaunchedEffect
        val s = BackupTransfer(mode, archive)
        server = s
        val (a, e) = s.start()
        address = a
        error = e
        busy = false
        status = when {
            e != null -> e
            mode == BackupTransfer.Mode.Export -> "手机扫码打开网页，点击下载备份文件"
            else -> "手机扫码打开网页，选择 .idjbackup 上传"
        }
        if (mode == BackupTransfer.Mode.Import) {
            for (bytes in s.uploads) {
                status = "已收到备份，正在合并恢复…"
                val text = runCatching { withContext(Dispatchers.IO) { AppBackup.restore(ctx, bytes).toastText } }
                    .getOrElse { "恢复失败：${it.message ?: "文件无效"}" }
                onResult(text)
                s.stop()
                onDismiss()
                return@LaunchedEffect
            }
        } else {
            // 手机下载完成（文件流关闭）即关闭二维码窗口，无需再按遥控器。
            for (unused in s.downloads) {
                onResult("备份已发送到手机")
                s.stop()
                onDismiss()
                return@LaunchedEffect
            }
        }
    }
    DisposableEffect(Unit) { onDispose { server?.stop() } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 24.dp).widthIn(max = if (isTv) 460.dp else 380.dp).fillMaxWidth()
                .glassSurface(RoundedCornerShape(24.dp), shadowRadius = 24.dp, fallbackAlpha = 2.4f).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(if (mode == BackupTransfer.Mode.Export) "导出备份到手机" else "从手机导入备份",
                color = c.text, fontSize = if (isTv) 22.sp else 19.sp, fontWeight = FontWeight.Bold)
            Text("手机与电视需在同一 Wi-Fi；二维码只在本窗口打开期间有效。",
                color = c.secondary, fontSize = if (isTv) 14.sp else 13.sp, textAlign = TextAlign.Center)

            val url = server?.content
            if (url != null) {
                QrCodeImage(url, Modifier.size(if (isTv) 240.dp else 210.dp).background(androidx.compose.ui.graphics.Color.White))
            } else if (busy) {
                GlassSpinner(size = 28.dp)
            }

            Text(error ?: status, color = if (error != null) c.danger else c.secondary,
                fontSize = if (isTv) 15.sp else 13.sp, textAlign = TextAlign.Center)
            address?.let { Text("http://$it", color = c.tertiary, fontSize = 12.sp) }

            GlassButton(
                "关闭", tone = ButtonTone.Glass, size = ButtonSize.Small,
                modifier = if (isTv) Modifier.focusRequester(closeFocus) else Modifier,
                onClick = { server?.stop(); onDismiss() },
            )
            Text("备份包含插件、插件账号会话、TVBox 配置、观看历史与收藏。",
                color = c.tertiary, fontSize = if (isTv) 13.sp else 11.sp, textAlign = TextAlign.Center)
        }
    }
}
