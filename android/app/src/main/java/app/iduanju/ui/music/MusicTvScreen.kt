package app.iduanju.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.music.MusicProviderHub
import app.iduanju.music.MusicTrack
import app.iduanju.ui.components.AdaptivePosterImage
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.GlassToast
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.dsCard
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.components.tvRemoteClick
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.launch

/**
 * 纯 TV 音乐页（遥控优先）。
 *
 * 设计约束：
 * - 焦点全部走 [tvFocusHighlight] + [tvRemoteClick]，与全工程同一套环和同一套确认键防抖；
 * - 焦点链：顶部「返回」→ 页签（左右切换）→ 曲目列表（上下）→ 迷你播放条，任一方向都能回到页签；
 * - 只追加新页面，不改 RootScreen 既有 tab 顺序与既有页面焦点规则；
 * - 音乐对象全部来自 IdjApp 的 lazy 实例，进入本页之前不创建 ExoPlayer，不拖慢启动。
 */
private enum class MusicTab(val label: String, val icon: ImageVector) {
    Discover("发现", Icons.Filled.MusicNote),
    Favorites("我的收藏", Icons.Filled.Favorite),
    Recents("最近播放", Icons.Filled.History),
}

@Composable
fun MusicTvScreen(onBack: () -> Unit) {
    val isTv = LocalTvMode.current
    if (!isTv) {
        // 手机 / 平板壳不挂音乐页：直接返回，避免出现半成品手机界面。
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val c = IdjThemeColors
    val ia = IdjApp.instance
    // 首次进入本页才构造 store / player（lazy）。
    val store = remember { ia.musicStore }
    val player = remember { ia.musicPlayer }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(MusicTab.Discover) }
    // 页签请求器与页面同寿命：切到「收藏」再切回「发现」时，返回键 / 刷新键仍要能指回页签。
    val tabFocus = remember { List(MusicTab.entries.size) { FocusRequester() } }
    val charts = remember { mutableStateListOf<app.iduanju.music.MusicChart>() }
    var loading by remember { mutableStateOf(false) }
    var loadedOnce by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedChartId by remember { mutableStateOf<String?>(null) }
    // 榜单行内部「当前选中项」的请求器：整个榜单行只有一个焦点目标，左右键在行内换榜。
    val chartRowFocus = remember { FocusRequester() }
    // 页签 / 榜单切换后要不要把焦点放到内容首行（进入页面时不抢，保持在页签上）。
    var focusListOnce by remember { mutableStateOf(false) }

    suspend fun loadCharts(force: Boolean) {
        if (loading) return
        loading = true
        error = null
        runCatching { MusicProviderHub.fetchCharts(store.enabledOnlineSources, store.cookieMap(), force = force) }
            .onSuccess { list ->
                charts.clear()
                charts.addAll(list)
                if (selectedChartId == null || list.none { it.id == selectedChartId }) selectedChartId = list.firstOrNull()?.id
                loadedOnce = true
            }
            .onFailure { error = it.message ?: "榜单加载失败" }
        loading = false
    }

    // 懒加载：进入「发现」页签才拉榜单，且只拉一次（force 由「刷新」显式触发）。
    LaunchedEffect(tab, loadedOnce) {
        if (tab == MusicTab.Discover && !loadedOnce && !loading) loadCharts(false)
    }

    // ── 焦点请求器：每个可聚焦节点一个，禁止复用（复用会导致目标不确定）。 ──
    val backFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    val miniPlayFocus = remember { FocusRequester() }
    val miniPrevFocus = remember { FocusRequester() }
    val miniNextFocus = remember { FocusRequester() }
    val miniFavFocus = remember { FocusRequester() }
    val refreshFocus = remember { FocusRequester() }

    // 当前页签曲目列表的请求器：列表重建（切页签 / 换榜单）时列表首行要重新绑定，所以每份列表一个。
    val rowRequests = remember { mutableStateMapOf<String, FocusRequester>() }
    val listKey = "${tab.name}|${selectedChartId.orEmpty()}"
    val listFocus = rowRequests.getOrPut(listKey) { FocusRequester() }

    // 进入页面：焦点落到「发现」页签（不是返回键——音乐页是根页签，返回键只用于回首页）。
    LaunchedEffect(Unit) {
        repeat(6) {
            kotlinx.coroutines.delay(120)
            if (runCatching { tabFocus[0].requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }

    fun currentTracks(): List<MusicTrack> = when (tab) {
        MusicTab.Discover -> charts.firstOrNull { it.id == selectedChartId }?.tracks.orEmpty()
        MusicTab.Favorites -> store.favorites
        MusicTab.Recents -> store.recents
    }

    fun playTrack(track: MusicTrack) {
        runCatching { player.play(track, currentTracks()) }
            .onFailure { GlassToast.show(it.message ?: "播放失败", long = true) }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        // ── 顶部栏：返回 + 标题 + 刷新（刷新仅「发现」页签显示） ──
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .focusRequester(backFocus)
                    .focusProperties { right = tabFocus[0]; down = tabFocus[0] }
                    .tvFocusHighlight(radius = 22.dp)
                    .tvRemoteClick(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = c.text, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(14.dp))
            Text("音乐", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (tab == MusicTab.Discover) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .focusRequester(refreshFocus)
                        .focusProperties { left = tabFocus[tabFocus.lastIndex]; down = tabFocus[tabFocus.lastIndex] }
                        .tvFocusHighlight(radius = 22.dp)
                        .tvRemoteClick(enabled = !loading, onClick = { scope.launch { loadCharts(true) } }),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Refresh, "刷新榜单", tint = if (loading) c.secondary else c.text, modifier = Modifier.size(20.dp)) }
            }
        }

        // ── 页签行：整行一个焦点目标，左右键切换页签，下键进入列表。 ──
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp).height(52.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicTab.entries.forEachIndexed { i, t ->
                val on = t == tab
                Row(
                    Modifier.height(44.dp)
                        .focusRequester(tabFocus[i])
                        .focusProperties {
                            left = if (i > 0) tabFocus[i - 1] else backFocus
                            right = if (i < tabFocus.lastIndex) tabFocus[i + 1] else if (t == MusicTab.Discover) refreshFocus else tabFocus[i]
                            down = if (tab == MusicTab.Discover && charts.isNotEmpty()) chartRowFocus else firstRowFocus
                            // 「上」键回顶部栏：有刷新键时去刷新键，没有（收藏 / 最近）时回返回键。
                            up = if (t == MusicTab.Discover) refreshFocus else backFocus
                        }
                        .clip(RoundedCornerShape(22.dp))
                        .tvFocusHighlight(radius = 22.dp)
                        .tvRemoteClick(onClick = {
                            if (tab != t) {
                                tab = t
                                focusListOnce = true
                            }
                        })
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(t.icon, null, tint = if (on) c.accent else c.secondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.label,
                        color = if (on) c.text else c.secondary,
                        fontSize = 18.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }

        // ── 榜单切换行（仅「发现」页签）：左右切榜，下键进入曲目。 ──
        if (tab == MusicTab.Discover && charts.isNotEmpty()) {
            val idx = charts.indexOfFirst { it.id == selectedChartId }.coerceAtLeast(0)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                    .focusRequester(chartRowFocus)
                    .focusProperties { up = tabFocus[tabFocus.lastIndex]; down = listFocus }
                    .clip(RoundedCornerShape(20.dp))
                    .tvFocusHighlight(radius = 20.dp)
                    .onPreviewKeyEvent { e ->
                        if (e.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (e.nativeKeyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                                // 已在最左：把焦点交还页签行，不让按键被吞掉（避免「焦点卡住」观感）。
                                if (idx <= 0) return@onPreviewKeyEvent false
                                charts.getOrNull(idx - 1)?.let { selectedChartId = it.id }
                                true
                            }
                            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (idx >= charts.lastIndex) return@onPreviewKeyEvent false
                                charts.getOrNull(idx + 1)?.let { selectedChartId = it.id }
                                true
                            }
                            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                                // 确认键：进入曲目列表首行，与 WebHTV 的「行内确认 = 下钻」一致。
                                runCatching { listFocus.requestFocus() }
                                true
                            }
                            else -> false
                        }
                    }
                    .focusable()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("榜单", color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(end = 6.dp))
                charts.forEachIndexed { i, chart ->
                    val on = i == idx
                    Row(
                        Modifier.height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            chart.name,
                            color = if (on) c.text else c.secondary,
                            fontSize = 16.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // ── 内容区 ──
        val tracks = currentTracks()
        val listState = rememberLazyListState()
        // 页签 / 榜单切换后把焦点落到内容首行（进入页面的首次不抢焦点）。
        LaunchedEffect(listKey, tracks.size, focusListOnce) {
            if (!focusListOnce || tracks.isEmpty()) return@LaunchedEffect
            repeat(6) {
                kotlinx.coroutines.delay(80)
                if (runCatching { listFocus.requestFocus() }.getOrDefault(false)) {
                    focusListOnce = false
                    return@LaunchedEffect
                }
            }
            focusListOnce = false
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab == MusicTab.Discover && loading && charts.isEmpty() -> CenterHint("正在加载榜单…")
                tab == MusicTab.Discover && error != null && charts.isEmpty() ->
                    CenterHint("${error}\n请确认已安装并启用音乐类 idj1 插件")
                tracks.isEmpty() -> CenterHint(
                    when (tab) {
                        MusicTab.Discover -> "该榜单暂无曲目"
                        MusicTab.Favorites -> "还没有收藏歌曲\n在播放条上按「收藏」即可加入"
                        MusicTab.Recents -> "还没有播放记录"
                    },
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    listState,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(tracks, key = { it.id }) { track ->
                        val index = tracks.indexOf(track)
                        TrackRow(
                            track = track,
                            playing = player.currentTrack?.id == track.id,
                            isPlaying = player.isPlaying,
                            isFavorite = store.isFavorite(track),
                            focusRequester = if (index == 0) listFocus else null,
                            focusUp = if (index == 0) {
                                if (tab == MusicTab.Discover && charts.isNotEmpty()) chartRowFocus else tabFocus[tabFocus.lastIndex]
                            } else null,
                            focusDown = if (index == 0) miniPlayFocus else null,
                            onPlay = { playTrack(track) },
                            onToggleFavorite = { store.toggleFavorite(track) },
                        )
                    }
                }
            }
        }

        // ── 迷你播放条：OK=播放/暂停，左右=快退/快进，上下=上/下一首 ──
        MiniBar(
            player = player,
            isFavorite = player.currentTrack?.let { store.isFavorite(it) } == true,
            playFocus = miniPlayFocus,
            prevFocus = miniPrevFocus,
            nextFocus = miniNextFocus,
            favFocus = miniFavFocus,
            tabUp = tabFocus[tabFocus.lastIndex],
            onToggleFavorite = {
                player.currentTrack?.let { t ->
                    store.toggleFavorite(t)
                    GlassToast.show(if (store.isFavorite(t)) "已收藏" else "已取消收藏")
                }
            },
        )
    }
}

@Composable
private fun CenterHint(text: String) {
    val c = IdjThemeColors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = c.secondary, fontSize = 17.sp, lineHeight = 26.sp)
    }
}

@Composable
private fun TrackRow(
    track: MusicTrack,
    playing: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    focusRequester: FocusRequester?,
    focusUp: FocusRequester?,
    focusDown: FocusRequester?,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val c = IdjThemeColors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // 方向规则写在 focusable 之前：tvRemoteClick 内部会创建焦点节点。
            .then(if (focusUp != null || focusDown != null) Modifier.focusProperties {
                focusUp?.let { up = it }
                focusDown?.let { down = it }
            } else Modifier)
            .clip(RoundedCornerShape(14.dp))
            .tvFocusHighlight(radius = 14.dp, scale = 1.01f)
            .tvRemoteClick(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(c.card),
            contentAlignment = Alignment.Center,
        ) {
            if (track.coverURL.isNotBlank()) {
                AdaptivePosterImage(track.coverURL, null, Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.MusicNote, null, tint = c.secondary, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = if (playing) c.accent else c.text,
                fontSize = 17.sp,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${track.primaryArtistName} · ${track.album.ifBlank { track.sourceDisplayLabel }}",
                color = c.secondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (playing) {
            Icon(
                if (isPlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                null, tint = c.accent, modifier = Modifier.size(18.dp).padding(end = 6.dp),
            )
        }
        Text(track.formattedDuration, color = c.secondary, fontSize = 14.sp, modifier = Modifier.padding(end = 10.dp))
        // 收藏按钮单独一个焦点目标；这里只做视觉标记，遥控路径由迷你条统一处理，避免列表内多一层焦点。
        if (isFavorite) Icon(Icons.Filled.Favorite, null, tint = c.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun MiniBar(
    player: app.iduanju.music.MusicPlayerController,
    isFavorite: Boolean,
    playFocus: FocusRequester,
    prevFocus: FocusRequester,
    nextFocus: FocusRequester,
    favFocus: FocusRequester,
    tabUp: FocusRequester,
    onToggleFavorite: () -> Unit,
) {
    val c = IdjThemeColors
    val track = player.currentTrack
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
            .dsCard(16.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(c.card),
            contentAlignment = Alignment.Center,
        ) {
            if (track != null && track.coverURL.isNotBlank()) {
                AdaptivePosterImage(track.coverURL, null, Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.MusicNote, null, tint = c.secondary, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track?.title ?: "未在播放",
                color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    track == null -> "从列表中选择一首歌"
                    player.isLoading -> "正在解析音源…"
                    else -> "${track.primaryArtistName} · ${track.formattedDuration}"
                },
                color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        MiniButton(Icons.Filled.SkipPrevious, "上一首", prevFocus, playFocus, null) { player.previousTrack() }
        MiniButton(
            if (player.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            if (player.isPlaying) "暂停" else "播放",
            playFocus, nextFocus, tabUp,
        ) { if (track != null) player.togglePlayPause() }
        MiniButton(Icons.Filled.SkipNext, "下一首", nextFocus, favFocus, null) { player.nextTrack() }
        MiniButton(if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "收藏", favFocus, null, null, onToggleFavorite)
    }
}

@Composable
private fun MiniButton(
    icon: ImageVector,
    label: String,
    focus: FocusRequester,
    right: FocusRequester?,
    up: FocusRequester?,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .focusRequester(focus)
            .focusProperties {
                right?.let { this.right = it }
                up?.let { this.up = it }
            }
            .tvFocusHighlight(radius = 22.dp)
            .tvRemoteClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = c.text, modifier = Modifier.size(22.dp)) }
}
