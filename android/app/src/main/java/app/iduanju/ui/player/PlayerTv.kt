package app.iduanju.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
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
import app.iduanju.IdjApp
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.theme.IdjDarkColors

/**
 * TV 播放器外壳（对齐 FongMi TV，仅在 [app.iduanju.ui.components.LocalTvMode] 下使用）：
 * - 左上：返回 · 标题 · 分辨率；下面一行弱化的集数。
 * - 右侧竖排圆形图标：播放信息 / 锁屏 / 弹幕 / 收藏。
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
            CircleBtn(Icons.AutoMirrored.Filled.ArrowBackIos, "返回", enabled, 44.dp, 20.dp, onClick = onBack)
            Spacer(Modifier.width(14.dp))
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

/** Right-hand vertical icon rail (FongMi: ⓘ / lock / danmaku). */
@Composable
internal fun TvSideRail(session: PlayerSession, ui: PlayerUi, enabled: Boolean, modifier: Modifier = Modifier) {
    val pc = IdjDarkColors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircleBtn(
            Icons.Filled.Info, "播放信息", true, 44.dp, 21.dp,
            tint = if (ui.showTech) pc.accent else Color.White,
        ) { ui.showTech = !ui.showTech }
        CircleBtn(
            if (ui.locked) Icons.Filled.Lock else Icons.Filled.LockOpen, if (ui.locked) "解锁" else "锁定", enabled, 44.dp, 21.dp,
            tint = if (ui.locked) pc.accent else Color.White,
        ) {
            ui.locked = !ui.locked
            ui.showChrome = true
            session.hint = if (ui.locked) "已锁定，按确认解锁" else "已解锁"
        }
        if (session.danmakuCapable && !session.channelList) {
            CircleBtn(
                Icons.Filled.ChatBubbleOutline, "弹幕", enabled, 44.dp, 21.dp,
                tint = if (ui.danmaku) pc.accent else Color.White,
            ) {
                ui.applyDanmaku(!ui.danmaku)
                session.hint = if (ui.danmaku) "弹幕：开启" else "弹幕：关闭"
            }
        }
        if (!session.queued) {
            val lib = IdjApp.instance.library
            if (session.channelList) {
                val tv = IdjApp.instance.tvbox
                val name = session.episode?.title.orEmpty()
                val fav = tv.isFavorite(name)
                CircleBtn(
                    if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, if (fav) "取消收藏频道" else "收藏频道",
                    enabled && name.isNotEmpty(), 44.dp, 21.dp, tint = if (fav) pc.accent else Color.White,
                ) {
                    tv.toggleFavorite(name)
                    session.hint = if (fav) "已取消收藏" else "已收藏频道"
                }
            } else {
                val fav = lib.isFavorite(session.seriesId)
                CircleBtn(
                    if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (fav) "取消收藏" else "收藏",
                    enabled, 44.dp, 21.dp, tint = if (fav) pc.accent else Color.White,
                ) { session.detail?.let { lib.toggleFavorite(session.seriesId, it.title, it.cover) } }
            }
        }
    }
}

/** 锁屏后唯一可见、可聚焦的解锁入口。 */
@Composable
internal fun TvLockedBadge(ui: PlayerUi, focus: FocusRequester, modifier: Modifier = Modifier) {
    Row(
        modifier.statusBarsPadding().padding(26.dp).clip(CircleShape).background(Color.Black.copy(0.46f))
            .focusRequester(focus).tvFocusHighlight(radius = 22.dp)
            .pressClick(0.92f, label = "解锁") { ui.locked = false; ui.showChrome = true }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Lock, null, tint = IdjDarkColors.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("已锁定 · 按确认解锁", color = Color.White.copy(0.86f), fontSize = 14.sp)
    }
}

/** 纯文字操作项：无图标、无卡片；当前生效项用主题色。 */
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
        modifier = (if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .pressClick(enabled = enabled, label = text, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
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
    // 顺序对齐 WebHTV view_control_vod_action.xml；仅保留本项目有真实动作的项目。
    // 下一集 · 上一集 · 选集 · 重置 · 换源 · 播放器 · 播放参数 · 倍速 · 画面 · 音轨字幕 · 弹幕 · 片头
    val hasPrev = if (session.queued) false else session.hasPrev
    val hasNext = if (session.queued) false else session.hasNext
    TvTextChip("下一集", ui.panel == PlayerPanel.Episodes, enabled && hasNext, first) { session.next() }
    TvTextChip("上一集", ui.panel == PlayerPanel.Episodes, enabled && hasPrev) { session.prev() }
    TvTextChip("选集", ui.panel == PlayerPanel.Episodes, enabled) { ui.toggle(PlayerPanel.Episodes) }
    TvTextChip("重置", false, enabled) { session.retry() }
    if (session.multiLine) {
        val line = session.line?.name?.ifBlank { null } ?: "线路 ${session.currentLineIndex + 1}"
        TvTextChip(line, ui.panel == PlayerPanel.Quality, enabled) { ui.toggle(PlayerPanel.Quality) }
    }
    // WebHTV 的“播放器”在本项目对应播放器设置面板；硬解切换尚无独立运行时能力，故不伪造动作。
    TvTextChip("播放器", ui.panel == PlayerPanel.More, enabled) { ui.toggle(PlayerPanel.More) }
    TvTextChip("播放参数", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
    TvTextChip("倍速 ${speedText(session.speed)}", session.speed != 1f, enabled) { ui.toggle(PlayerPanel.Speed) }
    TvTextChip(if (ui.fill) "画面 铺满" else "画面 适应", ui.fill, enabled) { ui.applyFill(!ui.fill) }
    TvTextChip("音轨字幕", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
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
    val openChannels = { if (dims.landscape) { ui.panel = null; ui.channelDrawer = !ui.channelDrawer } else ui.toggle(PlayerPanel.Channels) }
    // WebHTV view_control_live_action.xml：配置 · 直播源 · 播放 · 播放器 · 播放参数 · 倍速 · 画面 · 线路 · 音轨字幕 · 换源
    TvTextChip("配置", ui.panel == PlayerPanel.More, enabled, first) { ui.toggle(PlayerPanel.More) }
    TvTextChip("直播源", ui.channelDrawer || ui.panel == PlayerPanel.Channels, enabled) { openChannels() }
    TvTextChip(if (session.playing) "暂停" else "播放", false, enabled) { session.togglePlay(); ui.showChrome = true }
    if (meta?.guide == true) TvTextChip("节目单", ui.panel == PlayerPanel.Guide, enabled) { ui.toggle(PlayerPanel.Guide) }
    TvTextChip("播放器", ui.panel == PlayerPanel.More, enabled) { ui.toggle(PlayerPanel.More) }
    TvTextChip("播放参数", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
    TvTextChip("倍速 ${speedText(session.speed)}", session.speed != 1f, enabled) { ui.toggle(PlayerPanel.Speed) }
    TvTextChip(lineValue?.let { "线路 $it" } ?: "线路", ui.panel == PlayerPanel.Quality, enabled && n > 0) {
        if (n > 1) ui.toggle(PlayerPanel.Quality) else session.retry()
    }
    TvTextChip(if (ui.fill) "画面 铺满" else "画面 适应", ui.fill, enabled) { ui.applyFill(!ui.fill) }
    TvTextChip("音轨字幕", ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
    TvTextChip("换源", false, enabled) { session.switchSource() }
}

@Composable
private fun RowScope.TvReplayRow(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, enabled: Boolean, first: FocusRequester?) {
    val openChannels = { if (dims.landscape) { ui.panel = null; ui.channelDrawer = !ui.channelDrawer } else ui.toggle(PlayerPanel.Channels) }
    TvTextChip("配置", ui.panel == PlayerPanel.More, enabled, first) { ui.toggle(PlayerPanel.More) }
    TvTextChip("返回直播", true, enabled) { session.backToLive() }
    TvTextChip("节目单", ui.panel == PlayerPanel.Guide, enabled) { ui.toggle(PlayerPanel.Guide) }
    TvTextChip("频道", ui.channelDrawer, enabled) { openChannels() }
    TvTextChip("倍速 ${speedText(session.speed)}", session.speed != 1f, enabled) { ui.toggle(PlayerPanel.Speed) }
    TvTextChip("线路", ui.panel == PlayerPanel.Quality, enabled && session.streams.size > 1) { ui.toggle(PlayerPanel.Quality) }
}
