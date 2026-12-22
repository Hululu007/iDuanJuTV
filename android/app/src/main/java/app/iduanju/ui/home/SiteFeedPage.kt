package app.iduanju.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.cms.MacCMS
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.ui.components.*
import app.iduanju.ui.theme.IdjThemeColors
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-memory feed cache so navigating into DetailScreen and pressing Back never re-fetches the site/plugin
 * from scratch or loses the selected category and scroll position. Pull-to-refresh clears and reloads.
 */
private object FeedGridCache {
    class Bucket(
        val items: MutableList<HGSeries> = mutableListOf(),
        var page: Int = 1,
        var hasMore: Boolean = true,
        var loaded: Boolean = false,
        var firstIndex: Int = 0,
        var firstOffset: Int = 0,
    )
    val categories = HashMap<String, List<Pair<String, String>>>()
    val selectedTab = HashMap<String, Int>()
    val buckets = HashMap<String, Bucket>()

    fun bucket(key: String, cat: String): Bucket = buckets.getOrPut("$key|$cat") { Bucket() }
}

/** iOS HomeFeedPage for `.site(cms)`. */
@Composable
fun SiteFeedPage(site: CMSSite, onOpen: (String) -> Unit) {
    // P2-C：不再单独请求一次分类。FeedGrid 打开时本来就会拉第 1 页并在
    // `cat.isEmpty() && page == 1` 分支里解析并缓存分类；此前两处并发请求会让
    // 首页/切站点的首个请求慢一个完整 RTT。
    // 分类延后解析（性能第一批-5）：进站时才经 categoriesOf 解析本站分类并缓存。
    val cats = remember(site.key, site.categories) {
        listOf("" to "最新") + IdjApp.instance.cms.categoriesOf(site.key).map { it.id to it.name }
    }
    FeedGrid("cms:" + site.key, cats, { cat, page ->
        val o = MacCMS.fetch(site.api, buildMap { put("ac", "detail"); put("pg", page.toString()); if (cat.isNotEmpty()) put("t", cat) })
        if (cat.isEmpty() && page == 1) MacCMS.parseCategories(o).takeIf { it.isNotEmpty() }?.let { IdjApp.instance.cms.cacheCategories(site.key, it) }
        MacCMS.page(o, site.key, page)
    }, onOpen)
}

/** iOS HomeFeedPage for `.site(plugin)` (JSVideoProvider): 推荐 + the categories `home()` returned. */
@Composable
fun PluginFeedPage(p: app.iduanju.plugin.PluginStore.Installed, onOpen: (String) -> Unit) {
    val cacheKey = "plugin:" + p.id
    var cats by remember(p.id) { mutableStateOf(FeedGridCache.categories[cacheKey] ?: listOf("" to "推荐")) }
    FeedGrid(cacheKey, cats, { cat, page ->
        val v = IdjApp.instance.plugins.video(p.id)
        try {
            val r = v.list(cat, page)
            if (cat.isEmpty()) v.categories.takeIf { it.isNotEmpty() }?.let { cs ->
                val list = listOf("" to "推荐") + cs.map { it.id to it.name }
                FeedGridCache.categories[cacheKey] = list
                cats = list
            }
            r
        } catch (e: app.iduanju.core.plugin.PluginException) { throw Exception(e.friendly) }
    }, onOpen)
}

/** 最新/推荐 + category chips, 3-column poster grid with in-memory cache, pull-to-refresh, and paging. */
@Composable
fun FeedGrid(key: String, cats: List<Pair<String, String>>, load: (String, Int) -> app.iduanju.core.hongguo.HGPage, onOpen: (String) -> Unit) {
    val c = IdjThemeColors
    val scope = rememberCoroutineScope()
    var sel by remember(key) { mutableIntStateOf((FeedGridCache.selectedTab[key] ?: 0).coerceIn(0, (cats.size - 1).coerceAtLeast(0))) }
    val activeCat = cats.getOrNull(sel)?.first ?: ""
    val bucket = remember(key, activeCat) { FeedGridCache.bucket(key, activeCat) }
    val items = remember(key, activeCat) { mutableStateListOf<HGSeries>().apply { addAll(bucket.items) } }
    var page by remember(key, activeCat) { mutableIntStateOf(bucket.page) }
    var hasMore by remember(key, activeCat) { mutableStateOf(bucket.hasMore) }
    var loading by remember(key, activeCat) { mutableStateOf(false) }
    var refreshing by remember(key, activeCat) { mutableStateOf(false) }
    var error by remember(key, activeCat) { mutableStateOf<String?>(null) }
    var verify by remember(key, activeCat) { mutableStateOf<app.iduanju.core.util.VerificationRequiredException?>(null) }
    // One scroll position per category; the chip row keeps its own across them.
    val grid = rememberSaveable(key, activeCat, saver = LazyGridState.Saver) { LazyGridState(bucket.firstIndex, bucket.firstOffset) }
    val chips = rememberLazyListState()
    ReportScrolled { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 12 }

    DisposableEffect(key, activeCat, grid) {
        onDispose {
            bucket.firstIndex = grid.firstVisibleItemIndex
            bucket.firstOffset = grid.firstVisibleItemScrollOffset
        }
    }

    suspend fun more(reset: Boolean = false) {
        if (loading) return
        if (!reset && !hasMore) return
        loading = true
        if (reset) refreshing = true
        try {
            val targetPage = if (reset) 1 else page
            val p = withContext(Dispatchers.IO) { load(activeCat, targetPage) }
            if (reset) {
                items.clear()
                bucket.items.clear()
            }
            val seen = items.map { it.seriesId }.toHashSet()
            val fresh = p.items.filter { seen.add(it.seriesId) }
            items.addAll(fresh)
            bucket.items.addAll(fresh)
            hasMore = p.hasMore
            page = targetPage + 1
            bucket.hasMore = hasMore
            bucket.page = page
            bucket.loaded = true
            error = null
            verify = null
        } catch (e: CancellationException) { throw e }
        catch (e: app.iduanju.core.util.VerificationRequiredException) { verify = e; error = "需要验证" }
        catch (e: Exception) { error = e.message ?: "加载失败" }
        finally {
            loading = false
            refreshing = false
        }
    }
    LaunchedEffect(key, activeCat) {
        if (!bucket.loaded && items.isEmpty()) more()
    }
    // 性能第一批-4：分页触发提前（距末尾 6→12，约两行）：遥控快速下滑时下一页先到，
    // 不再滑到墙底才等网络。more() 有 loading/hasMore 守卫，不会重复请求。
    val nearEnd by remember(grid) { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 12 } }
    LaunchedEffect(nearEnd, items.size) { if (nearEnd && items.isNotEmpty()) more() }

    val metrics = LocalLayoutMetrics.current
    val cols = metrics.posterCols
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val pageColor = c.bg
    val gridBackdrop = if (LocalTvMode.current) null else rememberLayerBackdrop {
        drawRect(pageColor)
        drawContent()
    }
    Box(Modifier.fillMaxSize()) {
        GlassPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { more(reset = true) } },
            modifier = Modifier.fillMaxSize().then(if (gridBackdrop != null) Modifier.layerBackdrop(gridBackdrop) else Modifier),
        ) {
            LazyVerticalGrid(GridCells.Fixed(cols), state = grid, modifier = Modifier.fillMaxSize(),
                // 根页统一边距：左 rootStart(24) / 右 pagePadding(40) / 顶环留白 6 / 底 pageVertical(28)；
                // 列间距 14，5 列卡宽 161→约151，列数不变。
                contentPadding = PaddingValues(start = metrics.rootStartPadding, end = metrics.pagePadding, top = metrics.focusRingInset, bottom = rootBottomInset() + metrics.pageVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(metrics.posterGridGap), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (cats.size > 1) item("chips", full, "chips") {
                    CategoryChips(cats, sel, chips) { i ->
                        sel = i
                        FeedGridCache.selectedTab[key] = i
                    }
                }
                items(items, key = { it.seriesId }, contentType = { "poster" }) { HomePosterCard(it, onOpen) }
                if (items.isEmpty()) {
                    val v = verify
                    when {
                        v != null -> item("state", full, "state") { app.iduanju.huangguo.VerifyRequiredState(v) { scope.launch { more() } } }
                        error != null -> item("state", full, "state") { ErrorState("加载失败", note = error) { scope.launch { more() } } }
                        loading || !bucket.loaded -> items(cols * 3, key = { "skeleton$it" }, contentType = { "skeleton" }) { PosterSkeleton() }
                        else -> item("state", full, "state") {
                            EmptyState("该分类暂无内容", note = "部分采集站的父分类不直接提供资源，请选择动作片、国产剧等具体分类。", icon = Icons.Rounded.VideoLibrary)
                        }
                    }
                } else item("footer", full, "footer") {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        val v = verify
                        when {
                            loading && !refreshing -> GlassSpinner(size = 24.dp)
                            v != null -> app.iduanju.huangguo.VerifyRequiredState(v) { scope.launch { more() } }
                            error != null -> GlassTextButton(error!! + " · 点击重试", color = c.secondary, fontSize = 13.sp) { scope.launch { more() } }
                        }
                    }
                }
            }
        }
    }
}

/** Module chips of a site / plugin; the selected one is scrolled into view. */
@Composable
private fun CategoryChips(cats: List<Pair<String, String>>, selected: Int, state: LazyListState, onSelect: (Int) -> Unit) {
    LaunchedEffect(selected) {
        val visible = state.layoutInfo.visibleItemsInfo
        if (visible.isEmpty() || selected <= visible.first().index || selected >= visible.last().index) state.animateScrollToItem((selected - 1).coerceAtLeast(0))
    }
    // contentPadding 4 给焦点环留白（环外扩2+放大），offset -4 补偿使首个 chip 视觉左缘仍对齐海报墙。
    LazyRow(state = state, modifier = Modifier.offset(x = (-4).dp), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
        itemsIndexed(cats, contentType = { _, _ -> "chip" }) { i, (_, name) -> OptionChip(name, i == selected, minHeight = 34.dp) { onSelect(i) } }
    }
}

