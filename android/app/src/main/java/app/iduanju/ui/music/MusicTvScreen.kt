package app.iduanju.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import app.iduanju.IdjApp
import app.iduanju.music.MusicProviderHub
import app.iduanju.music.MusicAudioQuality
import app.iduanju.music.MusicTrack
import app.iduanju.ui.components.AdaptivePosterImage
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.GlassToast
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.rememberTvFocusLanding
import app.iduanju.ui.components.tvFocusMount
import app.iduanju.ui.components.dsCard
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.components.tvRemoteClick
import app.iduanju.ui.components.PillTone
import app.iduanju.tvbox.QrImportDialog
import app.iduanju.tvbox.QrImportServer
import app.iduanju.tvbox.TvDialog
import app.iduanju.tvbox.TvText
import app.iduanju.ui.profile.Group
import app.iduanju.ui.profile.LinkRow
import app.iduanju.ui.profile.SwitchRow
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
    Playlists("歌单", Icons.Filled.LibraryMusic),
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
    val metrics = LocalLayoutMetrics.current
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
    // 榜单逐榜一个焦点目标（修「榜单整行一个焦点、左右盲切」）：每张榜单卡独立请求器，
    // LazyRow 横向滚动跟随焦点；焦点落到哪张卡就选中哪个榜（见卡片 onFocusChanged）。
    val chartFocus = remember { mutableStateMapOf<String, FocusRequester>() }
    fun chartFocusOf(id: String) = chartFocus.getOrPut(id) { FocusRequester() }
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

    // 音乐插件更新统一走 idj 插件订阅自动更新（PluginStore.scheduleAutoUpdateOnStart），音乐页不再单独检查。

    // ── 焦点请求器：每个可聚焦节点一个，禁止复用（复用会导致目标不确定）。 ──
    val backFocus = remember { FocusRequester() }
    val miniPlayFocus = remember { FocusRequester() }
    val miniPrevFocus = remember { FocusRequester() }
    val miniNextFocus = remember { FocusRequester() }
    val miniFavFocus = remember { FocusRequester() }
    val miniModeFocus = remember { FocusRequester() }
    val miniLyricsFocus = remember { FocusRequester() }
    var showLyrics by remember { mutableStateOf(false) }
    // 「歌单」页签当前选中的歌单。
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    val playlistRowFocus = remember { FocusRequester() }
    // 设置页入口：放在顶部栏「音乐」标题右侧，不占页签行的搜索位置。
    // TV 版不设「刷新榜单」按钮：进页面/切页签会自动加载，避免多一个无意义焦点。
    val settingsFocus = remember { FocusRequester() }
    var showSettings by remember { mutableStateOf(false) }
    // 「发现」行的快捷入口：每日推荐 / 私人 FM。
    val dailyTracks = remember { mutableStateListOf<MusicTrack>() }
    var dailyLabel by remember { mutableStateOf<String?>(null) }
    var dailyLoading by remember { mutableStateOf(false) }

    // ── 音乐搜索（与榜单同一行） ──
    val searchFocus = remember { FocusRequester() }
    val qrFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }
    // 快捷入口（每日推荐 / 私人 FM）只在「发现」行首出现，单独一组请求器。
    val quickDailyFocus = remember { FocusRequester() }
    val quickFmFocus = remember { FocusRequester() }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MusicTrack>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var qrSearch by remember { mutableStateOf<app.iduanju.ui.search.QrSearchServer?>(null) }

    // 当前页签曲目列表的请求器：列表重建（切页签 / 换榜单 / 换搜索词）时首行要重新绑定，所以每份列表一个。
    val rowRequests = remember { mutableStateMapOf<String, FocusRequester>() }
    // 「发现」的列表身份要包含「当前在看推荐还是榜单」，否则每日推荐与榜单会共用同一个首行请求器。
    val listKey = "${tab.name}|${selectedChartId.orEmpty()}|${selectedPlaylistId.orEmpty()}|${searchQuery}|${dailyTracks.size}"
    val listFocus = rowRequests.getOrPut(listKey) { FocusRequester() }

    fun submitSearch(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        searchQuery = q
        searching = true
        searchError = null
        scope.launch {
            runCatching { MusicProviderHub.searchAll(q, store.enabledOnlineSources, store.nasTracks, store.cookieMap()) }
                .onSuccess {
                    searchResults = it
                    if (it.isEmpty()) searchError = "没有搜到「$q」"
                }
                .onFailure { searchError = it.message ?: "搜索失败" }
            searching = false
            focusListOnce = true
        }
    }

    fun clearSearch() {
        searchQuery = ""
        searchResults = null
        searchError = null
        focusListOnce = true
    }

    /** 选中某个榜单：清掉「每日推荐」占用，列表回到榜单内容。 */
    fun selectChart(id: String) {
        selectedChartId = id
        if (dailyTracks.isNotEmpty() || dailyLabel != null) {
            dailyTracks.clear()
            dailyLabel = null
        }
    }

    // 扫码窗口：手机推送关键词后自动关闭窗口、直接出结果，不再要求电视端再按一次确认。
    qrSearch?.let { srv ->
        app.iduanju.ui.search.QrSearchDialog(
            srv,
            onPush = { q -> qrSearch = null; submitSearch(q) },
            onDismiss = { qrSearch = null },
        )
    }

    // 音乐设置：独立对话框，焦点只在对话框内部串联，不改页面焦点链。
    if (showSettings) MusicTvSettingsDialog(onDismiss = { showSettings = false })

    // 歌词面板：独立对话框，不参与页面焦点链。
    if (showLyrics) MusicLyricsDialog(player) { showLyrics = false }

    // 进入页面：焦点落到「发现」页签（不是返回键——音乐页是根页签，返回键只用于回首页）。
    // 第 4 批：等页签节点挂载再请求，替代 6 次 × 120ms 盲重试。
    val landing = rememberTvFocusLanding("music")
    LaunchedEffect(Unit) {
        landing.await("music:tab0", tabFocus[0])
    }

    fun currentTracks(): List<MusicTrack> = when (tab) {
        // 「发现」：搜索结果 > 每日推荐 > 榜单；清空搜索即回到上一次选的推荐 / 榜单。
        MusicTab.Discover -> searchResults
            ?: dailyTracks.takeIf { it.isNotEmpty() }
            ?: charts.firstOrNull { it.id == selectedChartId }?.tracks.orEmpty()
        MusicTab.Playlists -> store.playlists.firstOrNull { it.id == selectedPlaylistId }?.tracks.orEmpty()
        MusicTab.Favorites -> store.favorites
        MusicTab.Recents -> store.recents
    }

    // 修「焦点断链」：下键目标只能指向已组合节点。列表为空时首行节点不存在，
    // 一律退到常驻的迷你播放条，绝不指向未挂节点的请求器（旧 firstRowFocus 从未挂节点）。
    fun listOrMiniFocus(): FocusRequester =
        if (currentTracks().isNotEmpty()) listFocus else miniPlayFocus
    /** 「发现」榜单区入口：当前选中榜的卡片；无榜单时退到列表首行 / 迷你条。 */
    fun chartOrListFocus(): FocusRequester =
        selectedChartId?.takeIf { id -> charts.any { it.id == id } }?.let { chartFocusOf(it) }
            ?: listOrMiniFocus()
    /** 页签下键：发现→快捷入口，歌单→歌单选择行（无歌单退列表），收藏/最近→列表首行。 */
    fun tabDownFocus(): FocusRequester = when (tab) {
        MusicTab.Discover -> quickDailyFocus
        MusicTab.Playlists -> if (store.playlists.isNotEmpty()) playlistRowFocus else listOrMiniFocus()
        MusicTab.Favorites, MusicTab.Recents -> listOrMiniFocus()
    }

    // 进入「歌单」时默认选中第一个，避免空页。
    LaunchedEffect(tab, store.playlists.size) {
        if (tab == MusicTab.Playlists) {
            val current = selectedPlaylistId
            if (current == null || store.playlists.none { it.id == current }) {
                selectedPlaylistId = store.playlists.firstOrNull()?.id
            }
        }
    }

    fun playTrack(track: MusicTrack) {
        runCatching { player.play(track, currentTracks()) }
            .onFailure { GlassToast.show(it.message ?: "播放失败", long = true) }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        // ── 顶部栏：返回 + 标题 + 设置 ──
        Row(
            Modifier.fillMaxWidth().padding(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .focusRequester(backFocus)
                    .focusProperties { right = tabFocus[0]; down = tabFocus[0] }
                    .tvFocusHighlight(radius = 22.dp)
                    .tvRemoteClick(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = c.text, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(14.dp))
            Text("音乐", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            // 音乐设置：电视端入口固定在标题右侧，焦点链「返回 ↔ 设置 ↔ 页签」。
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .focusRequester(settingsFocus)
                    .focusProperties {
                        left = backFocus
                        right = tabFocus[0]
                        down = tabFocus[0]
                    }
                    .tvFocusHighlight(radius = 22.dp)
                    .tvRemoteClick(onClick = { showSettings = true }),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Settings, "音乐设置", tint = c.text, modifier = Modifier.size(20.dp)) }
        }

        // ── 页签行：发现 / 我的收藏 / 最近播放 + 行尾音乐搜索（三个页签常驻同一位置） ──
        Row(
            Modifier.fillMaxWidth().padding(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 2.dp, bottom = 2.dp).height(46.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicTab.entries.forEachIndexed { i, t ->
                val on = t == tab
                Row(
                    Modifier.height(42.dp)
                        .tvFocusMount(if (i == 0) "music:tab0" else "music:tab$i", tabFocus[i])
                        .focusRequester(tabFocus[i])
                        .focusProperties {
                            left = if (i > 0) tabFocus[i - 1] else backFocus
                            // 最后一个页签右边就是搜索框（与图上红圈位置一致）。
                            right = if (i < tabFocus.lastIndex) tabFocus[i + 1] else searchFocus
                            // 「发现」下键先到快捷入口（每日推荐），其余页签直接进列表首行。
                            down = tabDownFocus()
                            // 「上」键回顶部栏：统一落到设置键，方向再左右去返回 / 页签。
                            up = settingsFocus
                        }
                        .clip(RoundedCornerShape(22.dp))
                        .tvFocusHighlight(radius = 22.dp)
                        .tvRemoteClick(onClick = {
                            if (tab != t) {
                                tab = t
                                // 切页签不丢搜索：回到「发现」时仍能一键清除上次的关键词。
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
            // 搜索区推到行尾：右侧留白吸收剩余宽度，搜索框贴着页签行右端。
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.width(240.dp).height(40.dp)
                    .focusRequester(searchFocus)
                    .focusProperties {
                        left = tabFocus[tabFocus.lastIndex]
                        right = qrFocus
                        up = settingsFocus
                        down = if (tab == MusicTab.Discover && searchResults == null) chartOrListFocus() else listOrMiniFocus()
                    }
                    .clip(RoundedCornerShape(21.dp))
                    .tvFocusHighlight(radius = 21.dp)
                    .tvRemoteClick(onClick = { qrSearch = app.iduanju.ui.search.QrSearchServer() })
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, tint = c.secondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        searching -> "搜索中…"
                        searchQuery.isNotBlank() -> searchQuery
                        else -> "搜索歌曲 / 歌手"
                    },
                    color = if (searchQuery.isNotBlank()) c.text else c.secondary,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (searchQuery.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(30.dp)
                            .focusRequester(clearFocus)
                            .focusProperties {
                                left = searchFocus
                                right = qrFocus
                                up = settingsFocus
                                down = if (tab == MusicTab.Discover && searchResults == null) chartOrListFocus() else listOrMiniFocus()
                            }
                            .clip(CircleShape)
                            .tvFocusHighlight(radius = 15.dp, scale = 1.02f)
                            .tvRemoteClick(onClick = { clearSearch() }),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "清除搜索", tint = c.secondary, modifier = Modifier.size(16.dp)) }
                }
            }
            // 扫码输入：搜索框右侧；手机扫码推送后自动关闭窗口并直接出结果。
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .focusRequester(qrFocus)
                    .focusProperties {
                        left = searchFocus
                        right = qrFocus
                        up = settingsFocus
                        down = if (tab == MusicTab.Discover && searchResults == null) chartOrListFocus() else listOrMiniFocus()
                    }
                    .tvFocusHighlight(radius = 21.dp)
                    .tvRemoteClick(onClick = { qrSearch = app.iduanju.ui.search.QrSearchServer() }),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.QrCodeScanner, "扫码输入搜索", tint = c.text, modifier = Modifier.size(22.dp)) }
        }

        // ── 榜单行（仅「发现」）：行首两个快捷入口 + 榜单卡片横排（逐榜一个焦点目标） ──
        if (tab == MusicTab.Discover) {
            val hasCharts = charts.isNotEmpty()
            Row(
                Modifier.fillMaxWidth().padding(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 每日推荐：拉一次缓存到内存，焦点下移直接进列表。
                QuickChip(
                    "每日推荐", Icons.Filled.MusicNote,
                    focus = quickDailyFocus,
                    left = searchFocus, right = quickFmFocus,
                    up = searchFocus, down = chartOrListFocus(),
                ) {
                    if (dailyLoading) return@QuickChip
                    dailyLoading = true
                    scope.launch {
                        val r = runCatching {
                            MusicProviderHub.fetchDailyRecommendations(store.enabledOnlineSources, store.cookieMap())
                        }.getOrNull()
                        dailyTracks.clear()
                        dailyTracks.addAll(r?.tracks.orEmpty())
                        dailyLabel = r?.subtitle
                        dailyLoading = false
                        if (dailyTracks.isEmpty()) GlassToast.show("暂无每日推荐，请先安装音乐插件", long = true)
                        else focusListOnce = true
                    }
                }
                Spacer(Modifier.width(10.dp))
                // 私人 FM：直接起播（列表进队列，下一首自动续）。
                QuickChip(
                    "私人 FM", Icons.Filled.PlayArrow,
                    focus = quickFmFocus,
                    left = quickDailyFocus, right = chartOrListFocus(),
                    up = searchFocus, down = chartOrListFocus(),
                ) {
                    scope.launch {
                        val r = runCatching {
                            MusicProviderHub.fetchPersonalFM(store.enabledOnlineSources, store.cookieMap())
                        }.getOrNull()
                        val list = r?.tracks.orEmpty()
                        if (list.isEmpty()) GlassToast.show("暂无私人 FM，请先安装音乐插件", long = true)
                        else {
                            runCatching { player.play(list.first(), list) }
                                .onFailure { GlassToast.show(it.message ?: "播放失败", long = true) }
                            dailyLabel = r?.sourceLabel
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                if (hasCharts) {
                    // 榜单卡片：LazyRow 横向滚动跟随焦点，溢出屏外的榜左右移动即可到达，不再盲切。
                    // 卡内左右不写死请求器（邻卡可能未组合，写死会卡死），走默认空间焦点搜索；
                    // 只写边界出口：首卡左回私人 FM、全卡上回搜索、下进曲目首行（空列表退迷你条）。
                    LazyRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(charts, key = { _, chart -> chart.id }) { i, chart ->
                            val on = chart.id == selectedChartId
                            ChartCard(
                                chart = chart,
                                selected = on,
                                focus = chartFocusOf(chart.id),
                                focusLeft = if (i == 0) quickFmFocus else null,
                                focusUp = searchFocus,
                                focusDown = listOrMiniFocus(),
                                onFocused = { if (chart.id != selectedChartId) selectChart(chart.id) },
                                onClick = {
                                    selectChart(chart.id)
                                    runCatching { listFocus.requestFocus() }
                                },
                            )
                        }
                    }
                } else if (loading) {
                    Text("榜单加载中…", color = c.secondary, fontSize = 15.sp)
                }
            }
        }

        // ── 歌单选择行（仅「歌单」）：整行一个焦点目标，左右换歌单，OK 播放第一首 ──
        if (tab == MusicTab.Playlists && store.playlists.isNotEmpty()) {
            val idx = store.playlists.indexOfFirst { it.id == selectedPlaylistId }.coerceAtLeast(0)
            Row(
                Modifier.fillMaxWidth().padding(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("歌单", color = c.secondary, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                Row(
                    Modifier.weight(1f, fill = false)
                        .focusRequester(playlistRowFocus)
                        .focusProperties {
                            left = tabFocus[MusicTab.Playlists.ordinal]
                            up = tabFocus[MusicTab.Playlists.ordinal]
                            down = listOrMiniFocus()
                        }
                        .onPreviewKeyEvent { e ->
                            if (e.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                            when (e.nativeKeyEvent.keyCode) {
                                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    val next = (idx - 1 + store.playlists.size) % store.playlists.size
                                    selectedPlaylistId = store.playlists[next].id
                                    true
                                }
                                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    val next = (idx + 1) % store.playlists.size
                                    selectedPlaylistId = store.playlists[next].id
                                    true
                                }
                                else -> false
                            }
                        }
                        .clip(RoundedCornerShape(10.dp))
                        .tvFocusHighlight(radius = 10.dp)
                        .tvRemoteClick(onClick = {
                            val pl = store.playlists.getOrNull(idx) ?: return@tvRemoteClick
                            pl.tracks.firstOrNull()?.let { playTrack(it) }
                                ?: GlassToast.show("这个歌单还没有歌曲", long = true)
                        })
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        store.playlists.getOrNull(idx)?.name.orEmpty(),
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${store.playlists[idx].tracks.size} 首 · ${idx + 1}/${store.playlists.size}",
                        color = c.secondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // ── 内容区 ──
        val tracks = currentTracks()
        val listState = rememberLazyGridState()
        // 换搜索词 / 换榜 / 换页签时列表回到顶部，否则用户看到的还是上一次的位置。
        LaunchedEffect(listKey) { runCatching { listState.scrollToItem(0) } }
        // 名次只在榜单语境有意义：搜索结果 / 每日推荐 / 收藏 / 最近不编名次。
        val showRank = tab == MusicTab.Discover && searchResults == null && dailyTracks.isEmpty()
        // 首行上键出口：从哪进来回哪去（搜索结果回搜索框、每日推荐回快捷入口、榜单回选中卡）。
        val firstRowUp: FocusRequester = when (tab) {
            MusicTab.Discover -> when {
                searchResults != null -> searchFocus
                dailyTracks.isNotEmpty() -> quickDailyFocus
                charts.isNotEmpty() -> chartOrListFocus()
                else -> quickDailyFocus
            }
            MusicTab.Playlists ->
                if (store.playlists.isNotEmpty()) playlistRowFocus else tabFocus[MusicTab.Playlists.ordinal]
            MusicTab.Favorites -> tabFocus[MusicTab.Favorites.ordinal]
            MusicTab.Recents -> tabFocus[MusicTab.Recents.ordinal]
        }
        // 页签 / 榜单切换后把焦点落到内容首行（进入页面的首次不抢焦点）。
        LaunchedEffect(listKey, tracks.size, focusListOnce) {
            if (!focusListOnce || tracks.isEmpty()) return@LaunchedEffect
            landing.await("music:list", listFocus, timeoutMs = 600)
            focusListOnce = false
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab == MusicTab.Discover && loading && charts.isEmpty() -> CenterHint("正在加载榜单…")
                tab == MusicTab.Discover && searching -> CenterHint("正在搜索「$searchQuery」…")
                tab == MusicTab.Discover && searchError != null && searchResults?.isEmpty() != false ->
                    CenterHint(searchError.orEmpty())
                tab == MusicTab.Discover && error != null && charts.isEmpty() ->
                    CenterHint("${error}\n请确认已安装并启用音乐类 idj1 插件")
                tab == MusicTab.Playlists && store.playlists.isEmpty() ->
                    CenterHint("还没有歌单\n可在手机端创建，或通过云端歌单同步")
                tracks.isEmpty() -> CenterHint(
                    when (tab) {
                        MusicTab.Discover -> if (searchQuery.isBlank()) "该榜单暂无曲目" else "没有搜到「$searchQuery」"
                        MusicTab.Playlists -> "这个歌单还没有歌曲"
                        MusicTab.Favorites -> "还没有收藏歌曲\n在播放条上按「收藏」即可加入"
                        MusicTab.Recents -> "还没有播放记录"
                    },
                )
                else -> LazyVerticalGrid(
                    // 双列 + 压缩行高：一屏约 14 首（旧单列 64dp 约 7 首）。
                    // 焦点路径：列内上下、行内左右走默认空间焦点搜索（邻项未组合时网格自动滚动跟随），
                    // 不写死邻项请求器避免指向未组合节点卡死；只给首行两项写上键出口，
                    // 末行下键由空间搜索落到迷你播放条。
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    // 横向边距放 contentPadding 而非 modifier padding：首尾列焦点环落在边距区内不被网格裁。
                    contentPadding = PaddingValues(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    gridItemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                        TrackRow(
                            track = track,
                            rank = if (showRank) index + 1 else null,
                            playing = player.currentTrack?.id == track.id,
                            isPlaying = player.isPlaying,
                            isFavorite = store.isFavorite(track),
                            focusRequester = if (index == 0) listFocus else null,
                            focusUp = if (index < 2) firstRowUp else null,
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
            modeFocus = miniModeFocus,
            lyricsFocus = miniLyricsFocus,
            // 迷你条上键走空间搜索回曲目网格（旧版写死跳页签，会越过整个列表）。
            tabUp = null,
            onToggleFavorite = {
                player.currentTrack?.let { t ->
                    store.toggleFavorite(t)
                    GlassToast.show(if (store.isFavorite(t)) "已收藏" else "已取消收藏")
                }
            },
            onCycleMode = {
                val m = player.cyclePlayMode()
                GlassToast.show("播放模式：${modeLabel(m)}")
            },
            onOpenLyrics = { showLyrics = true },
        )
    }
}

/** 歌词面板：当前行高亮 + 自动滚动。纯展示，不接管页面焦点。 */
@Composable
private fun MusicLyricsDialog(player: app.iduanju.music.MusicPlayerController, onDismiss: () -> Unit) {
    val c = IdjThemeColors
    val listState = rememberLazyListState()
    val lyricsCloseFocus = remember { FocusRequester() }
    val lines = player.lyrics
    LaunchedEffect(player.activeLyricIndex, lines.size) {
        if (lines.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(player.activeLyricIndex.coerceIn(0, lines.lastIndex)) }
        }
    }
    LaunchedEffect(Unit) { runCatching { lyricsCloseFocus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xF01E1811)).padding(horizontal = 40.dp, vertical = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("歌词", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        player.currentTrack?.let { "${it.title} · ${it.primaryArtistName}" } ?: "未在播放",
                        color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier.height(40.dp).focusRequester(lyricsCloseFocus)
                        .clip(RoundedCornerShape(20.dp))
                        .tvFocusHighlight(radius = 20.dp)
                        .tvRemoteClick(onClick = onDismiss)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("关闭", color = c.text, fontSize = 15.sp) }
            }
            Spacer(Modifier.height(18.dp))
            if (lines.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        if (player.currentTrack == null) "未在播放" else "暂无歌词",
                        color = c.secondary, fontSize = 17.sp,
                    )
                }
            } else {
                val current = player.activeLyricIndex
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), listState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(lines.size) { i ->
                        val line = lines[i]
                        Column {
                            Text(
                                line.text.ifBlank { " " },
                                color = if (i == current) c.accent else c.text.copy(alpha = 0.72f),
                                fontSize = if (i == current) 20.sp else 17.sp,
                                fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                                lineHeight = 28.sp,
                            )
                            line.translation?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = c.secondary, fontSize = 14.sp, lineHeight = 22.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterHint(text: String) {
    val c = IdjThemeColors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = c.secondary, fontSize = 17.sp, lineHeight = 26.sp)
    }
}

/** 「发现」行首的快捷入口（每日推荐 / 私人 FM）：一个胶囊 = 一个焦点目标。 */
@Composable
private fun QuickChip(
    label: String,
    icon: ImageVector,
    focus: FocusRequester,
    left: FocusRequester,
    right: FocusRequester,
    up: FocusRequester,
    down: FocusRequester,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    Row(
        Modifier.height(38.dp)
            .focusRequester(focus)
            .focusProperties { this.left = left; this.right = right; this.up = up; this.down = down }
            .clip(RoundedCornerShape(20.dp))
            .tvFocusHighlight(radius = 20.dp)
            .tvRemoteClick(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = c.text, fontSize = 15.sp, maxLines = 1)
    }
}

/**
 * 榜单卡片：封面 + 榜名 + 来源/首数（+ 更新标签或副标题）。
 * 选中态与焦点态分开表达：选中 = accentSoft 填充 + accentLine 描边 + 榜名加粗；
 * 焦点 = 共享 tvFocusHighlight 焦点环。焦点落到卡上即选中该榜，确认键进曲目首行。
 */
@Composable
private fun ChartCard(
    chart: app.iduanju.music.MusicChart,
    selected: Boolean,
    focus: FocusRequester,
    focusLeft: FocusRequester?,
    focusUp: FocusRequester,
    focusDown: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    val cover = chart.coverURLs.firstOrNull { it.isNotBlank() }
        ?: chart.tracks.firstOrNull { it.coverURL.isNotBlank() }?.coverURL.orEmpty()
    Row(
        Modifier.width(232.dp).height(64.dp)
            .focusRequester(focus)
            .focusProperties {
                focusLeft?.let { left = it }
                up = focusUp
                down = focusDown
            }
            // 只观察焦点做「焦点即选中」，不自造焦点环（环仍走 tvFocusHighlight）。
            .onFocusChanged { if (it.isFocused) onFocused() }
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) c.accentSoft else c.card)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) c.accentLine else c.cardBorder,
                shape = RoundedCornerShape(14.dp),
            )
            .tvFocusHighlight(radius = 14.dp, scale = 1.02f)
            .tvRemoteClick(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(c.card),
            contentAlignment = Alignment.Center,
        ) {
            if (cover.isNotBlank()) {
                AdaptivePosterImage(cover, null, Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.LibraryMusic, null, tint = c.secondary, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                chart.name,
                color = if (selected) c.text else c.secondary,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${chart.displaySourceLabel} · ${chart.tracks.size} 首",
                color = c.secondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            val extra = chart.updatedLabel.ifBlank { chart.subtitle }
            if (extra.isNotBlank()) {
                Text(
                    extra,
                    color = c.secondary.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 曲目小标：音质 / 来源。数据已有（qualityLabel / sourceDisplayLabel），旧行从不显示。 */
@Composable
private fun TrackBadge(text: String, accent: Boolean) {
    val c = IdjThemeColors
    Box(
        Modifier.widthIn(max = 72.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, if (accent) c.accentLine else c.cardBorder, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            color = if (accent) c.accent else c.secondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TrackRow(
    track: MusicTrack,
    rank: Int?,
    playing: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    focusRequester: FocusRequester?,
    focusUp: FocusRequester?,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val c = IdjThemeColors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (focusRequester != null) Modifier.tvFocusMount("music:list", focusRequester) else Modifier)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // 方向规则写在 focusable 之前：tvRemoteClick 内部会创建焦点节点。
            // 只写首行上键出口；其余方向走双列网格的默认空间焦点搜索。
            .then(if (focusUp != null) Modifier.focusProperties { up = focusUp } else Modifier)
            .clip(RoundedCornerShape(12.dp))
            .tvFocusHighlight(radius = 12.dp, scale = 1.01f)
            .tvRemoteClick(onClick = onPlay)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rank != null) {
            // 名次：前三高亮（第 1 名暖色、2/3 名主题色加粗），其余弱化。
            Text(
                rank.toString(),
                color = when (rank) {
                    1 -> c.accentWarm
                    2, 3 -> c.accent
                    else -> c.secondary
                },
                fontSize = if (rank <= 3) 18.sp else 14.sp,
                fontWeight = if (rank <= 3) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(26.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(c.card),
            contentAlignment = Alignment.Center,
        ) {
            if (track.coverURL.isNotBlank()) {
                AdaptivePosterImage(track.coverURL, null, Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.MusicNote, null, tint = c.secondary, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = if (playing) c.accent else c.text,
                fontSize = 16.sp,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (track.album.isNotBlank()) "${track.primaryArtistName} · ${track.album}"
                else track.primaryArtistName,
                color = c.secondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        if (playing) {
            Icon(
                if (isPlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                null, tint = c.accent, modifier = Modifier.size(18.dp).padding(end = 6.dp),
            )
        }
        // 双列只留一个徽标（音质优先、无音质显示来源）：双标会把歌名挤到约150dp，
        // 单标 + 上面收窄的名次/封面/内边距，歌名保底约180dp。
        val quality = track.qualityLabel.trim()
        val source = track.sourceDisplayLabel.trim()
        when {
            quality.isNotBlank() -> { TrackBadge(quality, accent = true); Spacer(Modifier.width(6.dp)) }
            source.isNotBlank() -> { TrackBadge(source, accent = false); Spacer(Modifier.width(6.dp)) }
        }
        Text(track.formattedDuration, color = c.secondary, fontSize = 13.sp, modifier = Modifier.padding(end = 2.dp))
        // 收藏只做视觉标记，遥控路径由迷你条统一处理，避免列表内多一层焦点。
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
    modeFocus: FocusRequester,
    lyricsFocus: FocusRequester,
    tabUp: FocusRequester?,
    onToggleFavorite: () -> Unit,
    onCycleMode: () -> Unit,
    onOpenLyrics: () -> Unit,
) {
    val c = IdjThemeColors
    val track = player.currentTrack
    // 一次性状态提示 5 秒后自动清除，恢复显示歌手/时长。
    val status = player.statusMessage
    LaunchedEffect(status) {
        if (status != null) {
            kotlinx.coroutines.delay(5_000)
            if (player.statusMessage == status) player.clearStatusMessage()
        }
    }
    val metrics = LocalLayoutMetrics.current
    Column(
        Modifier.fillMaxWidth().padding(start = metrics.rootStartPadding, end = metrics.pagePadding, top = 6.dp, bottom = 6.dp)
            .dsCard(16.dp).padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                        player.statusMessage != null -> player.statusMessage!!
                        else -> "${track.primaryArtistName} · ${track.formattedDuration}"
                    },
                    color = if (player.statusMessage != null) c.accent else c.secondary,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            MiniButton(Icons.Filled.SkipPrevious, "上一首", prevFocus, playFocus, null) { player.previousTrack() }
            MiniButton(
                if (player.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                if (player.isPlaying) "暂停" else "播放",
                playFocus, nextFocus, tabUp,
            ) { if (track != null) player.togglePlayPause() }
            MiniButton(Icons.Filled.SkipNext, "下一首", nextFocus, favFocus, null) { player.nextTrack() }
            MiniButton(if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "收藏", favFocus, modeFocus, null, onToggleFavorite)
            MiniChip(modeLabel(player.playMode), "播放模式", modeFocus, favFocus, lyricsFocus, null, onCycleMode)
            MiniChip("歌词", "歌词", lyricsFocus, modeFocus, null, null, onOpenLyrics)
        }
        // 进度条：只读展示（拖动仍交给播放器页/媒体键，避免与 TV 焦点链冲突）。
        val ratio = if (player.duration > 0.5) (player.currentTime / player.duration).coerceIn(0.0, 1.0) else 0.0
        Box(
            Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp)
                .clip(RoundedCornerShape(2.dp)).background(c.card),
        ) {
            Box(Modifier.fillMaxWidth(ratio.toFloat()).fillMaxHeight().background(c.accent))
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtClockSec(player.currentTime), color = c.secondary, fontSize = 11.sp)
            Text(fmtClockSec(player.duration), color = c.secondary, fontSize = 11.sp)
        }
    }
}

private fun modeLabel(mode: app.iduanju.music.MusicPlayMode): String = when (mode) {
    app.iduanju.music.MusicPlayMode.LOOP_ALL -> "列表循环"
    app.iduanju.music.MusicPlayMode.LOOP_ONE -> "单曲循环"
    app.iduanju.music.MusicPlayMode.SHUFFLE -> "随机"
}

private fun fmtClockSec(sec: Double): String {
    val total = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
private fun MiniChip(
    label: String,
    desc: String,
    focus: FocusRequester,
    left: FocusRequester?,
    right: FocusRequester?,
    up: FocusRequester?,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    Box(
        Modifier.height(36.dp).padding(horizontal = 3.dp)
            .focusRequester(focus)
            .focusProperties {
                left?.let { this.left = it }
                right?.let { this.right = it }
                up?.let { this.up = it }
            }
            .clip(RoundedCornerShape(18.dp))
            .tvFocusHighlight(radius = 18.dp)
            .tvRemoteClick(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = c.text, fontSize = 12.sp, maxLines = 1, modifier = Modifier.semantics { role = Role.Button }) }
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

// ══════════════════════════════════════════════════════════════════════════════════════════════
// 音乐设置：音质 / 播放与歌词 / 缓存 / NAS / 音效（订阅统一在 idj 插件订阅管理）
// ══════════════════════════════════════════════════════════════════════════════════════════════

/**
 * 音乐设置对话框（纯 TV）。
 *
 * 焦点链：标题栏「关闭」→ 播放音质首行 → 其余各组。所有节点共享 tvFocusHighlight。
 * 音乐订阅不再单独设入口，统一在「插件管理」的 idj 插件订阅中添加/更新/启停。
 */
@Composable
private fun MusicTvSettingsDialog(onDismiss: () -> Unit) {
    val c = IdjThemeColors
    val isTv = LocalTvMode.current
    val ia = IdjApp.instance
    val store = remember { ia.musicStore }
    val player = remember { ia.musicPlayer }
    val plugins = ia.plugins
    val scope = rememberCoroutineScope()

    var lastResult by remember { mutableStateOf<String?>(null) }
    var loginPluginId by remember { mutableStateOf<String?>(null) }
    var nasQr by remember { mutableStateOf<QrImportServer?>(null) }
    var nasNotice by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var nasDelete by remember { mutableStateOf<app.iduanju.music.MusicNASConfig?>(null) }

    val closeFocus = remember { FocusRequester() }
    val firstQualityFocus = remember { FocusRequester() }

    // 进入对话框焦点落到「关闭」，方向键立刻有可见焦点环。
    // 第 4 批：挂载等待，不再 6 次 × 100ms 盲重试。
    val landing = rememberTvFocusLanding("music-settings")
    LaunchedEffect(Unit) {
        landing.await("music-settings:close", closeFocus)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(20.dp)).background(c.bg).border(1.dp, c.cardBorder, RoundedCornerShape(20.dp)),
        ) {
            // 标题栏
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("音乐设置", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.height(40.dp)
                        .tvFocusMount("music-settings:close", closeFocus)
                        .focusRequester(closeFocus)
                        .focusProperties { down = firstQualityFocus }
                        .clip(RoundedCornerShape(20.dp))
                        .tvFocusHighlight(radius = 20.dp)
                        .tvRemoteClick(onClick = onDismiss)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("关闭", color = c.text, fontSize = 15.sp) }
            }
            HairlineRow()
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // ── 已安装音乐插件（TV 不提供账号扫码登录，账号由手机端同步）──
                if (!isTv) {
                val installed = plugins.musicPlugins()
                Group("音乐账号", footer = "按 OK 进入扫码登录（插件声明了 authQrStart/authQrPoll 时）；扫码由手机官方 App 完成。") {
                    if (installed.isEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                            Text("还没有安装音乐插件，先在「插件管理」的 idj 插件订阅里添加并安装。", color = c.secondary, fontSize = 14.sp)
                        }
                    } else {
                        installed.forEach { p ->
                            val logged = ia.pluginAccounts.isLoggedIn(p.id)
                            LinkRow(
                                p.name,
                                Icons.Filled.MusicNote,
                                trailing = if (logged) "已登录" else "未登录",
                                sub = "${p.id} · ${p.version}",
                                focusUp = firstQualityFocus,
                                onClick = { loginPluginId = p.id },
                            )
                        }
                    }
                }
                }

                // ── 音质：影响后续解析；正在播放时立即换源（保持进度）──
                Group("播放音质", footer = "优先音质越高越吃带宽；弱网盒子建议 320k。切换时保持当前进度。") {
                    MusicAudioQuality.entries.forEachIndexed { qi, q ->
                        val on = store.settings.preferredQuality == q
                        LinkRow(
                            q.label,
                            null,
                            trailing = if (on) "使用中" else q.shortBadge,
                            sub = q.detail,
                            tint = if (on) c.accent else null,
                            focusRequester = if (qi == 0) firstQualityFocus else null,
                            focusUp = if (qi == 0) closeFocus else null,
                            onClick = {
                                store.updateSettings { it.copy(preferredQualityId = q.id) }
                                if (player.currentTrack != null) runCatching { player.switchQuality(q) }
                                lastResult = "音质：${q.label}"
                            },
                        )
                    }
                }

                // ── 播放与歌词 ──
                Group("播放与歌词") {
                    SwitchRow(
                        "自动换源",
                        null,
                        "主源失败或只返回试听片段时，自动尝试其它已启用音源。",
                        store.settings.autoFallback,
                        { on -> store.updateSettings { it.copy(autoFallback = on) } },
                    )
                    SwitchRow(
                        "LRCLIB 歌词",
                        null,
                        "关闭后只用插件 / NAS 自带歌词。",
                        store.settings.lrclibEnabled,
                        { on -> store.updateSettings { it.copy(lrclibEnabled = on) } },
                    )
                }

                // ── 缓存 ──
                Group("离线缓存", footer = "播放完整版后自动缓存；按 LRU 淘汰。") {
                    LinkRow(
                        "已缓存 ${store.cachedCount} 首",
                        null,
                        trailing = store.formattedCacheSize,
                        onClick = { store.refreshCacheStats() },
                    )
                    LinkRow(
                        "清理缓存",
                        null,
                        sub = "删除全部已缓存音频",
                        onClick = {
                            store.clearCache()
                            lastResult = "缓存已清理"
                        },
                    )
                }

                // ── NAS 音乐（扫码添加，避免电视上输入地址）──
                Group("NAS 音乐", footer = "手机扫码推送 JSON：{\"name\":\"…\",\"kind\":\"navidrome\",\"url\":\"https://…\",\"user\":\"…\",\"pass\":\"…\"}") {
                    LinkRow(
                        "添加 NAS / OpenSubsonic",
                        Icons.Filled.QrCodeScanner,
                        sub = "手机扫码推送配置，推送后自动导入",
                        onClick = { nasQr = QrImportServer(title = "添加 NAS 音乐", hint = "手机推送 JSON 配置；推送后自动导入。", textPlaceholder = "{\"name\":\"…\",\"kind\":\"navidrome\",\"url\":\"https://…\"}", rows = 4) },
                    )
                    if (store.nasConfigs.isEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                            Text("还没有 NAS 音乐配置", color = c.secondary, fontSize = 14.sp)
                        }
                    } else {
                        store.nasConfigs.forEach { cfg ->
                            LinkRow(
                                cfg.name.ifBlank { cfg.serverURL },
                                Icons.Filled.LibraryMusic,
                                trailing = if (cfg.enabled) cfg.kind.label else "已停用",
                                sub = cfg.serverURL,
                                onClick = { nasDelete = cfg },
                            )
                        }
                    }
                }

                // ── 音效（均衡器）与睡眠定时 ──
                val fx = player.fxStore
                Group("音效", footer = "关闭均衡器时输出原始直通；开启后按所选预设做 10 段 DSP。") {
                    player.signalPath?.let { sp ->
                        LinkRow(
                            "当前输出",
                            null,
                            trailing = if (sp.isLossless) "无损" else "有损",
                            sub = "${sp.sourceStage} · ${sp.decodeStage} · ${sp.processingStage} · ${sp.outputStage}",
                            onClick = { },
                        )
                    }
                    SwitchRow(
                        "均衡器",
                        Icons.Filled.Settings,
                        "当前：${fx.settings.preset}",
                        fx.settings.on,
                        { on -> fx.update(fx.settings.copy(on = on)) },
                        focusUp = firstQualityFocus,
                    )
                    app.iduanju.music.MusicFXSettings.presets.forEach { preset ->
                        val on = fx.settings.on && fx.settings.preset == preset.name
                        LinkRow(
                            preset.name,
                            null,
                            trailing = if (on) "使用中" else null,
                            tint = if (on) c.accent else null,
                            onClick = {
                                fx.pick(preset)
                                lastResult = "音效：${preset.name}"
                            },
                        )
                    }
                }
                Group("睡眠定时") {
                    listOf(null to "关闭", 30 to "30 分钟", 60 to "60 分钟", 90 to "90 分钟").forEach { (min, label) ->
                        val on = (min == null && player.sleepRemainingSec == null) ||
                            (min != null && player.sleepRemainingSec != null && player.sleepRemainingSec!! <= min * 60 && player.sleepRemainingSec!! > (min - 30) * 60)
                        LinkRow(
                            label,
                            null,
                            trailing = if (on) "使用中" else null,
                            tint = if (on) c.accent else null,
                            onClick = { player.setSleepTimer(min) },
                        )
                    }
                }
            }
        }
    }

    // NAS 扫码添加：手机推送 JSON 后自动导入并关闭窗口。
    nasQr?.let { server ->
        QrImportDialog(
            server = server,
            notice = nasNotice,
            onPush = { raw ->
                val text = raw.trim()
                val parsed = runCatching {
                    val o = org.json.JSONObject(text)
                    val url = o.optString("url").trim()
                    if (!url.startsWith("http")) error("缺少合法的 url")
                    val kind = app.iduanju.music.MusicSourceKind.fromId(o.optString("kind"))
                    app.iduanju.music.MusicNASConfig(
                        id = "nas-${System.currentTimeMillis()}",
                        kindId = (if (kind.isNAS) kind else app.iduanju.music.MusicSourceKind.NAVIDROME).id,
                        name = o.optString("name").ifBlank { "NAS 音乐" },
                        serverURL = url,
                        username = o.optString("user").ifBlank { o.optString("username") },
                        passwordOrToken = o.optString("pass").ifBlank { o.optString("password") },
                    )
                }
                parsed.fold(
                    onSuccess = { cfg ->
                        store.saveNAS(cfg)
                        nasQr = null
                        nasNotice = null
                        lastResult = "已添加 NAS：${cfg.name}"
                    },
                    onFailure = { e -> nasNotice = ("配置格式错误：${e.message}") to true },
                )
            },
            onDismiss = { nasQr = null; nasNotice = null },
        )
    }

    nasDelete?.let { cfg ->
        TvDialog(
            "删除 NAS「${cfg.name}」？",
            "删除",
            onConfirm = {
                store.deleteNAS(cfg.id)
                nasDelete = null
                lastResult = "已删除 NAS：${cfg.name}"
            },
            onDismiss = { nasDelete = null },
        ) { }
    }

    if (!isTv) loginPluginId?.let { pid ->
        app.iduanju.ui.profile.PluginLoginDialog(
            pluginId = pid,
            onDismiss = { loginPluginId = null },
            onLoggedIn = { name -> lastResult = "已登录：$name" },
        )
    }
}

@Composable
private fun HairlineRow() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(IdjThemeColors.hairline))
}
