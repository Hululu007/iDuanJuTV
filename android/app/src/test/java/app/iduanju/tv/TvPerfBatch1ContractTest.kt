package app.iduanju.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 性能第一批 2–5 契约：
 * 2 BlurredCover TV 小图模糊；3 长视频预缓冲首帧+缓冲门禁、单并发；
 * 4 海报卡减层/请求限高/分页提前；5 Settings 出 Ready 门禁、收藏/分类延后解析、首页写盘防抖。
 */
class TvPerfBatch1ContractTest {
    private val blurred = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/BlurredCover.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/performance/DevicePerformanceProfile.kt")
    private val driver = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/LongVideoPrefetchDriver.kt")
    private val session = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")
    private val poster = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/AdaptivePosterImage.kt")
    private val design = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val library = TvRepo.read("android/app/src/main/java/app/iduanju/data/LibraryStore.kt")
    private val cms = TvRepo.read("android/app/src/main/java/app/iduanju/data/CMSStore.kt")
    private val backup = TvRepo.read("android/app/src/main/java/app/iduanju/data/AppBackup.kt")
    private val home = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/HomeScreen.kt")
    private val siteFeed = TvRepo.read("android/app/src/main/java/app/iduanju/ui/home/SiteFeedPage.kt")
    private val board = TvRepo.read("android/app/src/main/java/app/iduanju/ui/category/BoardScreen.kt")
    private val search = TvRepo.read("android/app/src/main/java/app/iduanju/ui/search/SearchScreen.kt")
    private val tvboxHub = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxHubScreen.kt")

    @Test fun blurredCoverTvDecodesSmallBlurredBitmap() {
        // TV 背景 96/120/160px 小图 + 一次性模糊，不再按 posterWidthPx*2 解码整张封面。
        assertTrue(profile.contains("blurredBackdropWidthPx: Int get() = when (tier) { Tier.LOW -> 96; Tier.MEDIUM -> 120; Tier.HIGH -> 160 }"))
        assertTrue(blurred.contains("blurredBackdropWidthPx"))
        assertTrue(blurred.contains(".size(widthPx, widthPx * 4 / 3)"))
        assertTrue(blurred.contains(".transformations(SoftBlur())"))
        assertFalse(blurred.contains("posterWidthPx * 2"))
        // 占位仍用已缓存的清晰封面，页面不空白打开。
        assertTrue(blurred.contains("placeholderMemoryCacheKey(url)"))
    }

    @Test fun longVideoPrefetchWaitsForFirstFrameAndBuffer() {
        // 门禁在 loadUnits 之前：连播放列表探测请求也不与起播抢带宽。
        val gate = driver.indexOf("awaitStartupGate()")
        val load = driver.indexOf("loadUnits()")
        assertTrue(gate in 0 until load)
        assertTrue(driver.contains("firstFrameShown()"))
        assertTrue(driver.contains("PrefetchSettings.START_BUFFERED_AHEAD_MS"))
        assertTrue(driver.contains("player.bufferedPosition - player.currentPosition"))
        // 首帧信号来自 PlayerSession.firstFrame。
        assertTrue(session.contains("LongVideoPrefetchDriver(player, p, budget) { firstFrame }"))
    }

    @Test fun posterCardLayersAreConditionalAndHeightBounded() {
        // 图标仅空封面/失败时组合；请求宽高双限。
        assertTrue(poster.contains("painter.state is AsyncImagePainter.State.Error"))
        assertTrue(poster.contains("if (failed) Icon(Icons.Outlined.Movie"))
        assertTrue(poster.contains(".size(profile.posterWidthPx, profile.posterHeightPx)"))
        // PosterArt 渐变仅 badge 时；非 TV 图标同样仅失败时。
        assertTrue(design.contains("if (!badge.isNullOrEmpty()) Box(Modifier.matchParentSize().background(Brush.verticalGradient"))
        assertTrue(design.contains("if (failed) Icon(Icons.Outlined.Movie"))
    }

    @Test fun pagingTriggersEarlierEverywhere() {
        // 距末尾 6/8/3/4 统一提前到 12。
        assertTrue(siteFeed.contains("grid.layoutInfo.totalItemsCount - 12"))
        assertTrue(tvboxHub.contains("i.totalItemsCount - 12"))
        assertTrue(board.contains("last >= items.size - 12"))
        assertTrue(search.contains("last >= items.size - 12"))
    }

    @Test fun settingsAndContentFilterLeaveReadyGate() {
        assertTrue(app.contains("val settings: SettingsStore by lazy"))
        assertTrue(app.contains("val contentFilter: app.iduanju.data.ContentFilterStore by lazy"))
        // 门禁只剩 library/cms/plugins 三项。
        val gate = app.substringAfter("private fun initializeTvStores()").substringBefore("HGPlayerDevice.storageDir")
        assertTrue(gate.contains("stage(\"library\")"))
        assertTrue(gate.contains("stage(\"cms\")"))
        assertTrue(gate.contains("stage(\"plugins\")"))
        assertFalse(gate.contains("stage(\"settings\")"))
        assertFalse(gate.contains("stage(\"content-filter\")"))
    }

    @Test fun favoritesAndCategoriesParseLazilyWithoutDataLoss() {
        // 收藏：构造期不解析，getter 首次访问补齐；save/flush 经 getter 取数不覆盖未加载收藏。
        assertTrue(library.contains("val favorites: MutableMap<String, Triple<String, String, Long>>"))
        assertTrue(library.contains("get() { ensureFavoritesLoaded(); return favoritesMap }"))
        val init = library.substringAfter("    init {").substringBefore("    val searchHistory")
        assertFalse(init.contains("\"fav\""))
        // 分类：构造期只留原始 JSON，categoriesOf 延后解析；save 序列化前补齐。
        assertTrue(cms.contains("pendingCategories"))
        assertTrue(cms.contains("fun categoriesOf(key: String): List<CMSCategory>"))
        assertTrue(cms.contains("it.copy(categories = categoriesOf(it.key)).toJSON()"))
        // 备份导出同样补齐分类与全量历史，不把延后解析的数据导成空/截断。
        assertTrue(backup.contains("app.cms.categoriesOf(it.key)"))
        assertTrue(backup.contains("app.library.fullHistory()"))
        // 首页分类 chips 经 categoriesOf 取数。
        assertTrue(siteFeed.contains("IdjApp.instance.cms.categoriesOf(site.key)"))
    }

    @Test fun homeSnapshotWriteIsDebouncedAndHydrateIsSingleFlight() {
        assertTrue(home.contains("scheduleSnapshotWrite()"))
        assertTrue(home.contains("snapshotWriteJob?.cancel()"))
        assertTrue(home.contains("delay(800)"))
        // load() 内不再直接写盘。
        val load = home.substringAfter("fun load(b: BoardSpec").substringBefore("scheduleSnapshotWrite()")
        assertFalse(load.contains("BoardSnapshot.write"))
        assertTrue(home.contains("hydrateJob"))
        assertTrue(home.contains("job.await()"))
    }
}
