package app.iduanju.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.components.tvFocusMount
import app.iduanju.ui.theme.IdjDarkColors

/**
 * TV 播放器外壳（对齐 FongMi TV，仅在 [app.iduanju.ui.components.LocalTvMode] 下使用）：
 * - 左上：标题 · 分辨率；下面一行弱化的集数（TV 不显示返回三角，BACK 键返回）。
 * - 底部：细进度条（左当前 · 右总长）+ 一行纯文字操作项，无图标、无玻璃卡片。
 *
 * 手机 / 平板仍走 PlayerChrome 的原有布局，这段代码不会被组合。
 */

@Composable
internal fun TvTopBar(
    session: PlayerSession, dims: PlayerDimens, label: String, enabled: Boolean, alpha: () -> Float,
    onBack: () -> Unit, modifier: Modifier = Modifier,
) {
    val d = session.detail
    Column(
        modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 30.dp).padding(top = 20.dp)
            .graphicsLayer { this.alpha = alpha() },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                d?.title.orEmpty().ifEmpty { if (session.channelList) session.episode?.title.orEmpty() else "" },
                color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            val res = session.tags.res.orEmpty()
            if (res.isNotBlank()) {
                Spacer(Modifier.width(14.dp))
                Text(res, color = Color.White.copy(0.55f), fontSize = 14.sp, maxLines = 1)
            }
        }
        if (label.isNotEmpty()) {
            Text(
                label, color = Color.White.copy(0.62f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 58.dp, top = 4.dp),
            )
        }
    }
}

/** 纯文字操作项：无图标；黑 28% 底衬保证亮画面上可读，圆角与焦点环一致（14dp）；当前生效项用主题色。 */
@Composable
internal fun TvTextChip(
    text: String, on: Boolean, enabled: Boolean, focus: FocusRequester? = null, onClick: () -> Unit,
) {
    val pc = IdjDarkColors
    Text(
        text,
        color = when {
            !enabled -> Color.White.copy(0.30f)
            on -> pc.accent
            else -> Color.White.copy(0.74f)
        },
        fontSize = 15.sp,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        // 首焦 chip 必须登记 mount：MENU 脉冲 landing.await("player:menu") 只认登记过的请求器，
        // 只挂 focusRequester 会让落点永远等不到（与 LandChip 同一约定）。
        modifier = (if (focus != null) Modifier.tvFocusMount("player:menu", focus).focusRequester(focus) else Modifier)
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.28f))
            .pressClick(enabled = enabled, label = text, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    )
}

/**
 * FongMi 风格底部控制区：细进度条（左当前 / 右总长）+ 一行纯文字按钮。
 * 进度条只负责显示与点击寻址，不进入焦点链（TV 用左右键 ±10s）。
 */
@Composable
internal fun TvConsole(
    session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, enabled: Boolean, seekPreview: SeekPreviewState,
    alpha: () -> Float, tvMenuFocus: FocusRequester?, modifier: Modifier,
) {
    Column(
        modifier.padding(horizontal = if (dims.tablet) 56.dp else 44.dp).padding(bottom = 30.dp)
            .graphicsLayer { this.alpha = alpha() },
    ) {
        if (session.live) {
            if (!session.channelList) LiveProgramLine(session, Modifier.fillMaxWidth().padding(bottom = 6.dp))
        } else {
            // WebHTV 的布局是“操作条在上、进度条在下”。
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (session.channelList) TvReplayRow(session, ui, dims, enabled, tvMenuFocus)
            else if (session.live) TvLiveRow(session, ui, dims, enabled, tvMenuFocus)
            else TvVodRow(session, ui, enabled, tvMenuFocus)
        }
        if (!session.live) {
            Spacer(Modifier.height(4.dp))
            PlayerTimeBar(session.clock, true, seekPreview, Modifier.fillMaxWidth(), total = true) {
                if (enabled) { session.seekTo(it); ui.showChrome = true }
            }
        }
    }
}

@Composable
private fun RowScope.TvVodRow(session: PlayerSession, ui: PlayerUi, enabled: Boolean, first: FocusRequester?) {
    val dm = session.danmakuCapable
    val showIntro by remember(session) { derivedStateOf { session.clock.pos < 15_000 && session.clock.dur > 45_000 } }
    // 用户确认的点播菜单：播放/暂停 · 上一集/下一集 · 选集 · 线路 · 倍速 · 画面 · 音轨字幕 ·
    // 播放器 · 重置 · 弹幕 · 跳过片头。不保留手机面板残留。
    val hasPrev = if (session.queued) false else session.hasPrev
    val hasNext = if (session.queued) false else session.hasNext
    TvTextChip(if (session.playing) "暂停" else "播放", false, enabled, first) { session.togglePlay(); ui.showChrome = true }
    // 下一集 / 上一集是一次性动作，不进入选集面板；只有「选集」本身才高亮选集面板。
    if (hasNext) TvTextChip("下一集", false, enabled) { session.next() }
    TvTextChip("上一集", false, enabled && hasPrev) { session.prev() }
    TvTextChip("选集", ui.panel == PlayerPanel.Episodes, enabled) { ui.toggle(PlayerPanel.Episodes) }
    if (session.multiLine) {
        val line = session.line?.name?.ifBlank { null } ?: "线路 ${session.currentLineIndex + 1}"
        TvTextChip(line, ui.panel == PlayerPanel.Quality, enabled) { ui.toggle(PlayerPanel.Quality) }
    }
    TvTextChip("倍速 ${speedText(session.speed)}", session.speed != 1f, enabled) { ui.toggle(PlayerPanel.Speed) }
    TvTextChip(if (ui.fill) "画面 铺满" else "画面 适应", ui.fill, enabled) { ui.applyFill(!ui.fill) }
    TvTextChip("音轨字幕", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
    // “播放器”保留为播放器设置面板；硬解切换尚无独立运行时能力，不伪造动作。
    TvTextChip("播放器", ui.panel == PlayerPanel.More, enabled) { ui.toggle(PlayerPanel.More) }
    TvTextChip("重置", false, enabled) { session.retry() }
    // WebHTV 有“定时 / 循环”，本项目已有真实定时能力，循环能力未实现不伪造。
    TvTextChip(if (session.sleepMode == 0) "定时 关" else if (session.sleepMode < 0) "定时 本集完" else "定时 ${session.sleepMode}分", session.sleepMode != 0, enabled) {
        session.setSleep(
            when (session.sleepMode) {
                0 -> 30
                30 -> 60
                60 -> -1
                else -> 0
            }
        )
    }
    if (dm) TvTextChip("弹幕 ${if (ui.danmaku) "开" else "关"}", ui.danmaku, enabled) {
        ui.applyDanmaku(!ui.danmaku)
        session.hint = if (ui.danmaku) "弹幕：开启" else "弹幕：关闭"
    }
    if (showIntro) TvTextChip("跳过片头", false, enabled) { session.seekTo(15_000) }
}

@Composable
private fun RowScope.TvLiveRow(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, enabled: Boolean, first: FocusRequester?) {
    val n = session.streams.size
    val i = session.streams.indexOfFirst { it.streamId == session.stream?.streamId }
    val lineValue = if (n > 1 && i >= 0) "${i + 1}/$n" else null
    val meta = remember(session.episode?.media) { session.episode?.let { ChannelMeta.of(it) } }
    // TV：频道列表统一走面板宿主（左侧竖列），不再走 channelDrawer 死分支。
    val openChannels = { ui.toggle(PlayerPanel.Channels) }
    TvTextChip(if (session.playing) "暂停" else "播放", false, enabled) { session.togglePlay(); ui.showChrome = true }
    TvTextChip(lineValue?.let { "线路 $it" } ?: "线路", ui.panel == PlayerPanel.Quality, enabled && n > 0, first) {
        if (n > 1) ui.toggle(PlayerPanel.Quality) else session.retry()
    }
    TvTextChip(if (ui.fill) "画面 铺满" else "画面 适应", ui.panel == PlayerPanel.Fill, enabled) { ui.toggle(PlayerPanel.Fill) }
    TvTextChip("音轨字幕", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
    if (meta?.guide == true) TvTextChip("节目单", ui.panel == PlayerPanel.Guide, enabled) { ui.toggle(PlayerPanel.Guide) }
    TvTextChip("直播源", ui.panel == PlayerPanel.Channels, enabled) { openChannels() }
    // WebHomeTV 的「换源」在直播菜单行保留（频道内已有多线路时左右键也能换）。
    // 换源是立即动作，不打开线路面板；否则会与「线路」同时高亮。
    TvTextChip("换源", false, enabled && session.canSwitchSource) {
        session.switchSource(1)
    }
}

@Composable
private fun RowScope.TvReplayRow(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, enabled: Boolean, first: FocusRequester?) {
    val openChannels = { ui.toggle(PlayerPanel.Channels) }
    TvTextChip("配置", ui.panel == PlayerPanel.More, enabled, first) { ui.toggle(PlayerPanel.More) }
    TvTextChip("返回直播", true, enabled) { session.backToLive() }
    TvTextChip("节目单", ui.panel == PlayerPanel.Guide, enabled) { ui.toggle(PlayerPanel.Guide) }
    TvTextChip("频道", ui.panel == PlayerPanel.Channels, enabled) { openChannels() }
    TvTextChip("倍速 ${speedText(session.speed)}", session.speed != 1f, enabled) { ui.toggle(PlayerPanel.Speed) }
    TvTextChip("线路", ui.panel == PlayerPanel.Quality, enabled && session.streams.size > 1) { ui.toggle(PlayerPanel.Quality) }
}
