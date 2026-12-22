package app.iduanju.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import app.iduanju.core.cms.CMSCategory
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.cms.MacCMS
import org.json.JSONArray

/** 苹果 CMS 采集站 list (iOS CMSStore, key stv.cms.sites). Adult sites stay hidden unless the gate is unlocked. */
class CMSStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)
    val sites = mutableStateListOf<CMSSite>()

    /**
     * 性能第一批-5：分类延后解析。构造期（TV Ready 门禁内）只解析站点骨架
     * （key/name/api/adult/enabled/origin，首页频道栏只需要这些），每站的 categories
     * 原始 JSON 先原样留存，首次 categoriesOf(key) 时才解析那一站并缓存。
     * 站点多、每站分类几十上百时，门禁内省掉整片分类 JSON 的对象构造。
     * save() 序列化时经 categoriesOf 取全量分类，绝不把未解析的分类写成空数组落盘。
     */
    private val pendingCategories = HashMap<String, String>()
    private val parsedCategories = HashMap<String, List<CMSCategory>>()

    init {
        try {
            val a = JSONArray(sp.getString(KEY, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                // 只取骨架字段（与 CMSSite.fromJSON 同口径），categories 不在此解析。
                val site = CMSSite(
                    o.optString("key"), o.optString("name"), o.optString("api"),
                    o.optBoolean("adult"), o.optBoolean("enabled", true),
                    emptyList(), o.optString("origin", "manual"),
                )
                o.optJSONArray("categories")?.takeIf { it.length() > 0 }?.let { pendingCategories[site.key] = it.toString() }
                sites.add(site)
            }
        } catch (_: Exception) {}
    }

    /** 某站分类（延后解析 + 缓存）；新添加/已缓存分类的站点直接返回其 categories。 */
    @Synchronized
    fun categoriesOf(key: String): List<CMSCategory> {
        parsedCategories[key]?.let { return it }
        val site = sites.firstOrNull { it.key == key }
        if (site != null && site.categories.isNotEmpty()) return site.categories
        val raw = pendingCategories.remove(key) ?: return site?.categories ?: emptyList()
        val cats = runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getJSONObject(it).let { c -> CMSCategory(c.optString("id"), c.optString("name")) } }
        }.getOrDefault(emptyList())
        parsedCategories[key] = cats
        return cats
    }

    private fun save() {
        // 未解析分类经 categoriesOf 补齐后再序列化，防止延后解析把磁盘分类清掉。
        val arr = JSONArray(sites.map { it.copy(categories = categoriesOf(it.key)).toJSON() })
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    fun site(key: String): CMSSite? = sites.firstOrNull { it.key == key }
    val visibleSites: List<CMSSite> get() = sites.filter { it.enabled && (!it.adult || adultUnlocked) }
    private val adultState = androidx.compose.runtime.mutableStateOf(sp.getBoolean("gate.adult", false))
    /** Compose state so home / search / 频道 / 漫画 re-filter as soon as the gate changes in 我的。 */
    var adultUnlocked: Boolean
        get() = adultState.value
        set(v) { adultState.value = v; sp.edit().putBoolean("gate.adult", v).apply() }

    /** Validates by fetching the class list (blocking; call off the main thread), then saves. */
    fun add(name: String, apiRaw: String, adult: Boolean, origin: String = "manual"): CMSSite {
        val api = MacCMS.normalize(apiRaw)
        val cats = MacCMS.fetchCategories(api)
        return saveValidated(name, api, adult, origin, cats)
    }

    fun saveValidated(name: String, api: String, adult: Boolean, origin: String, cats: List<CMSCategory>): CMSSite {
        val host = runCatching { java.net.URI(api).host }.getOrNull() ?: "采集站"
        var s = CMSSite(CMSSite.key(api), name.ifBlank { host }, api, adult, true, cats, origin)
        val i = sites.indexOfFirst { it.key == s.key }
        if (i >= 0) { s = s.copy(enabled = sites[i].enabled); sites[i] = s } else sites.add(s)
        synchronized(this) { pendingCategories.remove(s.key); parsedCategories.remove(s.key) }
        save(); return s
    }
    fun remove(key: String) {
        sites.removeAll { it.key == key }
        synchronized(this) { pendingCategories.remove(key); parsedCategories.remove(key) }
        save()
    }
    fun setEnabled(key: String, on: Boolean) { val i = sites.indexOfFirst { it.key == key }; if (i >= 0) { sites[i] = sites[i].copy(enabled = on); save() } }
    fun cacheCategories(key: String, cats: List<CMSCategory>) {
        val i = sites.indexOfFirst { it.key == key }; if (i < 0 || categoriesOf(key) == cats) return
        sites[i] = sites[i].copy(categories = cats)
        synchronized(this) { pendingCategories.remove(key); parsedCategories.remove(key) }
        save()
    }

    /** 备份恢复：按 key 覆盖合并，已有分类缓存为空时保留本机分类。 */
    fun mergeSites(incoming: List<CMSSite>): Int {
        if (incoming.isEmpty()) return 0
        var n = 0
        for (s in incoming) {
            if (s.key.isEmpty() || s.api.isEmpty()) continue
            val i = sites.indexOfFirst { it.key == s.key }
            if (i < 0) {
                sites.add(s)
                synchronized(this) { pendingCategories.remove(s.key); parsedCategories.remove(s.key) }
                n++
            } else {
                val cur = sites[i]
                // 本机分类可能尚未解析：经 categoriesOf 取，避免把延后解析的分类合并丢掉。
                val merged = s.copy(categories = s.categories.ifEmpty { categoriesOf(cur.key) })
                sites[i] = merged
                if (merged.categories.isNotEmpty()) synchronized(this) { pendingCategories.remove(s.key); parsedCategories.remove(s.key) }
                n++
            }
        }
        if (n > 0) save()
        return n
    }

    companion object { const val KEY = "stv.cms.sites" }
}
