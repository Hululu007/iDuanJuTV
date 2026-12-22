package app.iduanju.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Watch progress (iOS WatchProgress) — local only, SharedPreferences JSON. */
data class WatchProgress(
    val seriesId: String, val title: String, val cover: String,
    val episodeIndex: Int, val episodeNumber: Int, val seconds: Double, val duration: Double, val updatedAt: Long,
    /** Channel name and group of a live list; empty for dramas. */
    val episodeTitle: String = "", val episodeGroup: String = "",
) {
    val fraction: Float get() = if (duration > 0) (seconds / duration).toFloat().coerceIn(0f, 1f) else 0f
    val isLive: Boolean get() = seriesId.startsWith("tvl:")
    val resumeLabel: String get() = when {
        isLive && episodeTitle.isNotEmpty() -> "直播 · $episodeTitle"
        isLive -> "直播"
        else -> "看到第${episodeNumber}集"
    }
}

/** iOS LibraryStore: history (continue watching) + favourites + per-series playback choices. Main thread only. */
class LibraryStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)
    // Progress is recorded every few seconds while playing: serialising up to 200 entries must not cost a frame.
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var pendingSave: Job? = null

    // P1：构造期只解析首页继续观看需要的前 N 条；全量历史（最多 200 条）等真正需要
    // （继续观看流 / 进度查询 / 写入）时一次性补齐。低端盒子冷启动的 JSON 开销挪出 Ready 门禁。
    private val historyLoaded = java.util.concurrent.atomic.AtomicBoolean(false)
    private val HOME_HISTORY = 24
    val history = mutableStateListOf<WatchProgress>()
    // 性能第一批-5：收藏延后解析。构造期（TV Ready 门禁内）不再解析 fav JSON，
    // 首次真正访问 favorites（我的/收藏页/详情/备份/save）时才一次性补齐。
    // 所有内部读写都走 favorites getter；save()/flush() 也经 getter 取数，
    // 不会出现「收藏还没加载就被空表覆盖落盘」。
    private val favoritesMap = mutableStateMapOf<String, Triple<String, String, Long>>()
    private val favoritesLoaded = java.util.concurrent.atomic.AtomicBoolean(false)
    val favorites: MutableMap<String, Triple<String, String, Long>>
        get() { ensureFavoritesLoaded(); return favoritesMap }

    private val favoritesLock = Any()
    private fun ensureFavoritesLoaded() {
        if (favoritesLoaded.get()) return
        synchronized(favoritesLock) {
            if (favoritesLoaded.get()) return
            runCatching {
                val f = JSONObject(sp.getString("fav", "{}"))
                f.keys().forEach { k -> f.getJSONObject(k).let { favoritesMap[k] = Triple(it.optString("title"), it.optString("cover"), it.optLong("at")) } }
            }
            favoritesLoaded.set(true)
        }
    }
    private val lineChoice = LinkedHashMap<String, String>()
    private val qualityChoice = LinkedHashMap<String, String>()

    init {
        runCatching { loadHistoryInto(history, take = HOME_HISTORY) }
        runCatching { readMap("lineChoice", lineChoice) }
        runCatching { readMap("qualityChoice", qualityChoice) }
    }

    val searchHistory = mutableStateListOf<String>().apply {
        runCatching { val a = JSONArray(sp.getString("search", "[]")); for (i in 0 until a.length()) add(a.getString(i)) }
    }
    fun addSearch(q: String) { searchHistory.remove(q); searchHistory.add(0, q); while (searchHistory.size > 20) searchHistory.removeAt(20); saveSearch() }
    fun removeSearch(q: String) { searchHistory.remove(q); saveSearch() }
    fun clearSearch() { searchHistory.clear(); saveSearch() }
    private fun saveSearch() { sp.edit().putString("search", JSONArray(searchHistory.toList()).toString()).apply() }

    val continueWatching: List<WatchProgress> get() { ensureHistoryLoaded(); return history.sortedByDescending { it.updatedAt } }
    /** 全量历史快照（备份导出用）：先补齐延后解析的部分，避免只导出首页前 24 条。 */
    fun fullHistory(): List<WatchProgress> { ensureHistoryLoaded(); return history.toList() }
    fun progress(sid: String): WatchProgress? { ensureHistoryLoaded(); return history.firstOrNull { it.seriesId == sid } }

    private fun loadHistoryInto(into: MutableList<WatchProgress>, take: Int) {
        val a = JSONArray(sp.getString("history", "[]"))
        val n = minOf(take, a.length())
        for (i in 0 until n) a.getJSONObject(i).let {
            into.add(WatchProgress(it.getString("sid"), it.optString("title"), it.optString("cover"), it.optInt("idx"),
                it.optInt("ep", 1), it.optDouble("sec", 0.0), it.optDouble("dur", 0.0), it.optLong("at"), it.optString("epTitle"), it.optString("epGroup")))
        }
    }

    /** 全量历史一次性补齐：跳过已加载的 seriesId，保持顺序。 */
    private fun ensureHistoryLoaded() {
        if (historyLoaded.getAndSet(true)) return
        val have = history.map { it.seriesId }.toHashSet()
        runCatching {
            val a = JSONArray(sp.getString("history", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                val p = WatchProgress(it.getString("sid"), it.optString("title"), it.optString("cover"), it.optInt("idx"),
                    it.optInt("ep", 1), it.optDouble("sec", 0.0), it.optDouble("dur", 0.0), it.optLong("at"), it.optString("epTitle"), it.optString("epGroup"))
                if (p.seriesId !in have) history.add(p)
            }
        }
    }

    fun record(p: WatchProgress) {
        ensureHistoryLoaded()
        history.removeAll { it.seriesId == p.seriesId }
        history.add(0, p)
        while (history.size > 200) history.removeAt(history.size - 1)
        save()
    }
    fun clearHistory() { historyLoaded.set(true); history.clear(); save() }
    fun removeProgress(sid: String) { ensureHistoryLoaded(); history.removeAll { it.seriesId == sid }; save() }
    fun isFavorite(sid: String) = favorites.containsKey(sid)
    fun toggleFavorite(sid: String, title: String, cover: String) {
        val nowFavorite = favorites.remove(sid) == null
        if (nowFavorite) favorites[sid] = Triple(title, cover, System.currentTimeMillis())
        save()
        // 已登录片源插件：把收藏状态同步到站点（节流 / 失败只写日志，不影响本地）。
        app.iduanju.core.plugin.PluginVideo.parseSid(sid)?.let { (pid, rawSid) ->
            runCatching { app.iduanju.IdjApp.instance.pluginAccounts.syncFavoriteAsync(pid, rawSid, nowFavorite) }
        }
    }

    /** 云端观看历史合并：同一 seriesId 取 updatedAt 更新的一条，最多保留 200 条。 */
    fun mergeCloudWatchHistory(incoming: List<WatchProgress>) {
        if (incoming.isEmpty()) return
        ensureHistoryLoaded()
        val byId = LinkedHashMap<String, WatchProgress>()
        for (p in history) byId[p.seriesId] = p
        for (p in incoming) {
            val cur = byId[p.seriesId]
            if (cur == null || p.updatedAt > cur.updatedAt) byId[p.seriesId] = p
        }
        history.clear()
        history.addAll(byId.values.sortedByDescending { it.updatedAt }.take(200))
        save()
    }

    /** 云端收藏合并：同一 sid 取时间更新的一条。 */
    fun mergeCloudFavorites(incoming: List<Triple<String, Pair<String, String>, Long>>) {
        if (incoming.isEmpty()) return
        var changed = false
        for ((sid, pair, at) in incoming) {
            val cur = favorites[sid]
            if (cur == null || at > cur.third) {
                favorites[sid] = Triple(pair.first, pair.second, at)
                changed = true
            }
        }
        if (changed) save()
    }

    // ── per-series playback choices ─────────────────────────────────────────────────────────────────────

    /** 线路 chosen by hand for this title (`HGPlayLine.id`). */
    fun preferredLine(sid: String): String? = lineChoice[sid]
    fun setPreferredLine(sid: String, lineId: String?) = choose("lineChoice", lineChoice, sid, lineId)
    /** 画质 label chosen by hand for this title. */
    fun preferredQuality(sid: String): String? = qualityChoice[sid]
    fun setPreferredQuality(sid: String, quality: String?) = choose("qualityChoice", qualityChoice, sid, quality)

    private fun choose(key: String, map: LinkedHashMap<String, String>, sid: String, value: String?) {
        map.remove(sid)
        if (!value.isNullOrEmpty()) map[sid] = value
        while (map.size > 300) map.remove(map.keys.first())
        sp.edit().putString(key, JSONObject(map as Map<*, *>).toString()).apply()
    }
    private fun readMap(key: String, into: MutableMap<String, String>) {
        val o = JSONObject(sp.getString(key, "{}") ?: "{}")
        o.keys().forEach { into[it] = o.optString(it) }
    }

    private fun save() {
        val h = history.toList()
        val fav = favorites.toMap()
        pendingSave?.cancel()
        pendingSave = io.launch {
            delay(120)
            val a = JSONArray()
            h.forEach { a.put(JSONObject().put("sid", it.seriesId).put("title", it.title).put("cover", it.cover).put("idx", it.episodeIndex)
                .put("ep", it.episodeNumber).put("sec", it.seconds).put("dur", it.duration).put("at", it.updatedAt).put("epTitle", it.episodeTitle).put("epGroup", it.episodeGroup)) }
            val f = JSONObject()
            fav.forEach { (k, v) -> f.put(k, JSONObject().put("title", v.first).put("cover", v.second).put("at", v.third)) }
            sp.edit().putString("history", a.toString()).putString("fav", f.toString()).apply()
        }
    }

    /** 立即落盘（备份 / 迁移前调用），跳过 120ms 防抖。 */
    fun flush() {
        ensureHistoryLoaded()
        pendingSave?.cancel()
        val a = JSONArray()
        history.forEach {
            a.put(JSONObject().put("sid", it.seriesId).put("title", it.title).put("cover", it.cover).put("idx", it.episodeIndex)
                .put("ep", it.episodeNumber).put("sec", it.seconds).put("dur", it.duration).put("at", it.updatedAt)
                .put("epTitle", it.episodeTitle).put("epGroup", it.episodeGroup))
        }
        val f = JSONObject()
        favorites.forEach { (k, v) -> f.put(k, JSONObject().put("title", v.first).put("cover", v.second).put("at", v.third)) }
        sp.edit().putString("history", a.toString()).putString("fav", f.toString())
            .putString("search", JSONArray(searchHistory.toList()).toString()).apply()
    }

    /** 从磁盘重新读取历史 / 收藏 / 搜索（备份恢复后调用）。 */
    fun reloadFromPrefs() {
        runCatching {
            history.clear()
            historyLoaded.set(false)
            ensureHistoryLoaded()
            // 直接写底层 map 并标记已加载，避免 getter 先把旧收藏解析一遍再清掉。
            synchronized(favoritesLock) {
                favoritesMap.clear()
                val f = JSONObject(sp.getString("fav", "{}"))
                f.keys().forEach { k -> f.getJSONObject(k).let { favoritesMap[k] = Triple(it.optString("title"), it.optString("cover"), it.optLong("at")) } }
                favoritesLoaded.set(true)
            }
            searchHistory.clear()
            val s = JSONArray(sp.getString("search", "[]"))
            for (i in 0 until s.length()) searchHistory.add(s.getString(i))
        }
    }
}
