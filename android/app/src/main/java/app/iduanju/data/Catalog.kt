package app.iduanju.data

import app.iduanju.IdjApp
import app.iduanju.core.cms.MacCMS
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGResolvedVideo
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.plugin.PluginException
import app.iduanju.core.plugin.PluginVideo
import app.iduanju.core.util.ProviderException
import app.iduanju.core.tvbox.LiveKey
import app.iduanju.core.tvbox.TVBoxId
import app.iduanju.performance.DevicePerformanceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Routes a namespaced series id to its provider (红果 by default, "cms:<key>:<id>" → MacCMS, "plugin:<id>:…" → idj1 plugin,
 * "tvb:<uid>:<vod_id>" → TVBox site, "tvl:<uid>" → TVBox live list).
 */
object Catalog {
    private const val DETAIL_TTL_MS = 5 * 60_000L
    private val previewHints = BoundedLruCache<String, Pair<String, String>>(256)
    private val channelHints = BoundedLruCache<String, LiveKey>(64)
    private val detailCache = BoundedLruCache<String, Pair<HGSeriesDetail, Long>>(16)
    private val detailLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** 有界 LRU：避免浏览不同影片时缓存无上限膨胀；容量按设备档位调整（见 [BoundedLruCache.resizeTo]）。 */
    private class BoundedLruCache<K, V>(initialCapacity: Int) {
        private val max by lazy { DevicePerformanceProfile.current(IdjApp.instance).detailCacheEntries }
        private val map by lazy { object : LinkedHashMap<K, V>(initialCapacity, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
        } }
        operator fun get(k: K): V? = synchronized(map) { map[k] }
        operator fun set(k: K, v: V) { synchronized(map) { map[k] = v } }
        fun remove(k: K): V? = synchronized(map) { map.remove(k) }
        fun clear() = synchronized(map) { map.clear() }
        fun trimHalf() { synchronized(map) { val drop = map.size / 2; map.keys.take(drop).forEach { map.remove(it) } } }
    }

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
        !app.iduanju.core.huangguo.HuangguoClient.isHuangguo(sid)

    private fun cmsSite(sid: String) = MacCMS.parseSid(sid)?.first?.let { IdjApp.instance.cms.site(it) }
        ?: throw ProviderException.invalid("采集站已删除")

    private fun plugin(sid: String): PluginVideo = PluginVideo.pluginId(sid)?.let { IdjApp.instance.plugins.video(it) }
        ?: throw ProviderException.invalid("插件已删除")

    private inline fun <T> friendly(f: () -> T): T = try { f() } catch (e: PluginException) { throw ProviderException(e.friendly) }

    private fun cachedDetail(sid: String): HGSeriesDetail? {
        val hit = detailCache[sid] ?: return null
        if (System.currentTimeMillis() - hit.second < DETAIL_TTL_MS && hit.first.episodes.isNotEmpty()) return hit.first
        detailCache.remove(sid)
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
        val out = if (TVBoxId.isTVBox(sid)) IdjApp.instance.tvbox.detailAsync(sid)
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
        else -> throw ProviderException.invalid("请先在「我的 → 插件」导入对应片源插件")
    }

    /**
     * [resolve] off the main thread. TVBox 用站点自身的异步包装，避免占住它唯一的解析线程；
     * 插件 / CMS / TG 源也可能发起网络或本地 IO，统一交给 IO 调度器，保证电视端播放切集不卡 UI。
     */
    suspend fun resolveAsync(ep: HGEpisode): HGResolvedVideo = when {
        TVBoxId.isTVBox(ep.vid) -> IdjApp.instance.tvbox.resolveAsync(ep)
        else -> withContext(Dispatchers.IO) { resolve(ep) }
    }

    /** 低内存回调：把详情缓存和预取提示缩到一半 / 清空，避免其它页面被逐出时仍保留大对象。 */
    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            previewHints.clear()
            channelHints.clear()
            detailCache.clear()
            detailLocks.clear()
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            previewHints.trimHalf()
            channelHints.clear()
            detailCache.trimHalf()
        }
    }
}
