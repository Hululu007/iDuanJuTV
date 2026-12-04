package app.iduanju.data

import app.iduanju.IdjApp
import app.iduanju.core.cms.MacCMS
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGResolvedVideo
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.plugin.PluginException
import app.iduanju.core.plugin.PluginVideo
import app.iduanju.core.util.ProviderException
import app.iduanju.core.tg.TGVideo
import app.iduanju.core.tvbox.LiveKey
import app.iduanju.core.tvbox.TVBoxId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Routes a namespaced series id to its provider (红果 by default, "cms:<key>:<id>" → MacCMS, "plugin:<id>:…" → idj1 plugin,
 * "tvb:<uid>:<vod_id>" → TVBox site, "tvl:<uid>" → TVBox live list).
 */
object Catalog {
    private const val DETAIL_TTL_MS = 5 * 60_000L
    private val previewHints = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val channelHints = java.util.concurrent.ConcurrentHashMap<String, LiveKey>()
    private val detailCache = java.util.concurrent.ConcurrentHashMap<String, Pair<HGSeriesDetail, Long>>()
    private val detailLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun rememberPreview(sid: String, title: String, cover: String) {
        if (sid.isNotEmpty() && (title.isNotEmpty() || cover.isNotEmpty())) {
            previewHints[sid] = title to cover
        }
    }

    /** The live channel a tap means; the route only carries its number. */
    fun rememberChannel(sid: String, key: LiveKey) { channelHints[sid] = key }

    /** [number]'s channel: the one just tapped, else the one last watched under that number. */
    fun channel(sid: String, number: Int): LiveKey = channelHints.remove(sid)?.takeIf { it.number == number }
        ?: IdjApp.instance.library.progress(sid)?.takeIf { it.episodeNumber == number }?.let { LiveKey(number, it.episodeGroup, it.episodeTitle) } ?: LiveKey(number, "", "")

    fun peekCover(sid: String): String {
        previewHints[sid]?.second?.takeIf { it.isNotEmpty() }?.let { return it }
        detailCache[sid]?.first?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.progress(sid)?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.favorites[sid]?.second?.takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    fun peekTitle(sid: String): String {
        previewHints[sid]?.first?.takeIf { it.isNotEmpty() }?.let { return it }
        detailCache[sid]?.first?.title?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.progress(sid)?.title?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.favorites[sid]?.first?.takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    fun isCMS(sid: String) = sid.startsWith("cms:")
    fun isTVBox(sid: String) = TVBoxId.isVod(sid)
    /** A live channel list: no timeline, no progress, never cached. */
    fun isLive(sid: String) = TVBoxId.isLive(sid)
    fun isHongguo(sid: String) = !TVBoxId.isTVBox(sid) && !isCMS(sid) && !PluginVideo.isPlugin(sid) &&
        !app.iduanju.core.huangguo.HuangguoClient.isHuangguo(sid) && !TGVideo.isTG(sid)

    private fun cmsSite(sid: String) = MacCMS.parseSid(sid)?.first?.let { IdjApp.instance.cms.site(it) }
        ?: throw ProviderException.invalid("采集站已删除")

    private fun plugin(sid: String): PluginVideo = PluginVideo.pluginId(sid)?.let { IdjApp.instance.plugins.video(it) }
        ?: throw ProviderException.invalid("插件已删除")

    private inline fun <T> friendly(f: () -> T): T = try { f() } catch (e: PluginException) { throw ProviderException(e.friendly) }

    private fun cachedDetail(sid: String): HGSeriesDetail? {
        val hit = detailCache[sid] ?: return null
        if (System.currentTimeMillis() - hit.second < DETAIL_TTL_MS && hit.first.episodes.isNotEmpty()) return hit.first
        detailCache.remove(sid, hit)
        return null
    }

    /** 正在预取的 sid，避免遥控器在卡片间移动时对同一部剧重复发请求。 */
    private val prefetchInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 预取并发上限：最多 2 个，避免和首屏请求 / 播放抢插件 QuickJS 与带宽。 */
    private val prefetchSlots by lazy {
        val n = app.iduanju.performance.DevicePerformanceProfile.current(IdjApp.instance).detailPrefetchConcurrency
        java.util.concurrent.Semaphore(n.coerceAtLeast(1), true)
    }

    /**
     * 电视端「焦点停留即预热」：卡片获得焦点后延迟调用，把详情写进 [detailCache]，
     * 用户按下确认时详情页直接命中缓存。失败静默（真正的加载仍由详情页自己做）。
     */
    suspend fun prefetch(sid: String) {
        if (sid.isEmpty() || isLive(sid)) return
        if (app.iduanju.performance.DevicePerformanceProfile.current(IdjApp.instance).detailPrefetchConcurrency == 0) return
        if (cachedDetail(sid) != null) return
        if (!prefetchInFlight.add(sid)) return
        if (!prefetchSlots.tryAcquire()) {
            prefetchInFlight.remove(sid)
            return
        }
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            withContext(Dispatchers.IO) { detail(sid, web = false) }
            android.util.Log.i("IDJ-Perf", "prefetch $sid in ${android.os.SystemClock.elapsedRealtime() - started}ms")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 预取是加分项，失败留给详情页重试。
        } finally {
            prefetchSlots.release()
            prefetchInFlight.remove(sid)
        }
    }

    fun detail(sid: String, web: Boolean = true): HGSeriesDetail {
        cachedDetail(sid)?.let { cached ->
            if (!web || !isHongguo(sid) || cached.cast.isNotEmpty() || cached.tags.isNotEmpty()) return cached
        }
        val lock = detailLocks.computeIfAbsent(sid) { Any() }
        return synchronized(lock) {
            cachedDetail(sid)?.let { cached ->
                if (!web || !isHongguo(sid) || cached.cast.isNotEmpty() || cached.tags.isNotEmpty()) return@synchronized cached
                val enriched = enrich(sid, cached) ?: cached
                return@synchronized enriched
            }
            val loaded = when {
                TVBoxId.isTVBox(sid) -> IdjApp.instance.tvbox.detail(sid).also { if (it.title.isEmpty()) it.title = peekTitle(sid); if (it.cover.isEmpty()) it.cover = peekCover(sid) }
                isCMS(sid) -> MacCMS.detail(cmsSite(sid), sid)
                PluginVideo.isPlugin(sid) -> friendly { plugin(sid).detail(sid) }
                TGVideo.isTG(sid) -> IdjApp.instance.tg.let { TGVideo.detail(it.client, sid, it.channel(sid.removePrefix("tg:").substringBefore(':'))) }
                else -> throw ProviderException.invalid("请先在「我的 → 插件」导入对应片源插件")
            }
            if (loaded.episodes.isNotEmpty() && !isLive(sid)) detailCache[sid] = loaded to System.currentTimeMillis()
            rememberPreview(sid, loaded.title, loaded.cover)
            loaded
        }
    }

    /**
     * [detail] off the main thread. A TVBox lookup ends together with its caller: the site may have only one thread, and what
     * the user opens next must not wait for what was left.
     */
    suspend fun load(sid: String): HGSeriesDetail {
        val started = android.os.SystemClock.elapsedRealtime()
        val out = if (TVBoxId.isTVBox(sid)) runInterruptible(Dispatchers.IO) { detail(sid, web = false) }
        else withContext(Dispatchers.IO) { detail(sid, web = false) }
        android.util.Log.i("IDJ-Perf", "Catalog.load($sid) ${android.os.SystemClock.elapsedRealtime() - started}ms eps=${out.episodes.size}")
        return out
    }

    /** Second-pass official web enrichment for Hongguo (cast / tags / rating), mirroring iOS Catalog.enriched. */
    fun enrich(sid: String, base: HGSeriesDetail): HGSeriesDetail? {
        if (!isHongguo(sid) || (base.cast.isNotEmpty() && base.tags.isNotEmpty())) return null
        val w = try { app.iduanju.core.hongguo.HGDetailExtras.webDetail(sid) } catch (_: Exception) { return null }
        val cur = cachedDetail(sid) ?: base
        val out = app.iduanju.core.hongguo.HGDetailExtras.enrich(cur, w)
        if (out.episodes.isNotEmpty()) detailCache[sid] = out to System.currentTimeMillis()
        rememberPreview(sid, out.title, out.cover)
        return out
    }

    fun resolve(ep: HGEpisode): HGResolvedVideo = when {
        TVBoxId.isTVBox(ep.vid) -> IdjApp.instance.tvbox.resolve(ep)
        isCMS(ep.vid) -> MacCMS.resolve(cmsSite(ep.vid), ep)
        PluginVideo.isPlugin(ep.vid) -> friendly { plugin(ep.vid).resolve(ep) }
        TGVideo.isTG(ep.vid) -> TGVideo.resolve(IdjApp.instance.tg.client, ep)
        else -> throw ProviderException.invalid("请先在「我的 → 插件」导入对应片源插件")
    }
}
