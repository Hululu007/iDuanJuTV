package app.iduanju.data

import android.content.Context
import android.util.Base64
import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.plugin.PluginBundle
import app.iduanju.core.plugin.PluginSubscription
import app.iduanju.core.tvbox.LenientJson
import app.iduanju.core.tvbox.TVBoxState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 数据备份与迁移（TV 裁剪版，格式与手机版互通）。
 *
 * 容器：`"IDJB" + 0x01` + RFC1951 raw deflate(JSON)，扩展名 `.idjbackup`。
 * JSON 顶层：magic / version / createdAt / appVersion / portable / androidPrefsBase64 /
 * pluginFiles / tvboxFiles。
 *
 * 覆盖：观看历史、收藏、搜索历史、采集站、插件订阅、插件包（含 storage / cookies）、
 * 插件账号资料、TVBox 仓库与状态、少量设置项。恢复一律「合并」，本机更新的记录优先。
 */
object AppBackup {
    const val FILE_EXTENSION = "idjbackup"
    private const val MAGIC = "idjbackup-v1"
    private val BINARY_HEADER = byteArrayOf(0x49, 0x44, 0x4A, 0x42, 0x01) // "IDJB" + v1
    private const val MAX_FILE = 2 shl 20
    private const val MAX_SMALL = 512 shl 10
    private val BACKUP_PREFS = listOf("idj", "library")

    data class RestoreSummary(
        val plugins: Int = 0,
        val cmsSites: Int = 0,
        val favorites: Int = 0,
        val history: Int = 0,
        val tvboxRepos: Int = 0,
    ) {
        val toastText: String get() {
            val parts = ArrayList<String>()
            if (plugins > 0) parts += "插件 $plugins 个"
            if (cmsSites > 0) parts += "采集站 $cmsSites 个"
            if (history > 0) parts += "历史 $history 条"
            if (favorites > 0) parts += "收藏 $favorites 条"
            if (tvboxRepos > 0) parts += "TVBox 配置 $tvboxRepos 个"
            return if (parts.isEmpty()) "备份已导入，没有可合并的新数据" else "已导入：" + parts.joinToString(" · ")
        }
    }

    fun isBackupData(data: ByteArray): Boolean {
        if (data.size < BINARY_HEADER.size) return false
        if (!data.copyOfRange(0, BINARY_HEADER.size).contentEquals(BINARY_HEADER)) return false
        return true
    }

    suspend fun createBackupData(ctx: Context): ByteArray {
        val app = IdjApp.instance
        withContext(Dispatchers.Main.immediate) { app.library.flush() }
        runCatching { app.tvboxOrNull?.flushForBackup() }

        // 只把 Compose 状态快照切到主线程；文件读取（插件包 / storage / cookies）留在 IO。
        val snap = withContext(Dispatchers.Main.immediate) {
            Snapshot(
                history = app.library.fullHistory(),
                favorites = app.library.favorites.map { (sid, v) -> FavEntry(sid, v.first, v.second, v.third) },
                search = app.library.searchHistory.toList(),
                // 分类延后解析：导出前经 categoriesOf 补齐，否则未进过站的分类会以空数组进备份。
                cms = app.cms.sites.map { it.copy(categories = app.cms.categoriesOf(it.key)).toJSON() },
                subscriptions = app.plugins.subscriptions.map { it.toJSON() },
                plugins = app.plugins.plugins.toList(),
                accounts = app.pluginAccounts.exportProfiles(),
            )
        }
        // 其余全是文件读取 + Base64 + deflate，统一放 IO，避免任何调用方在主线程同步执行。
        return withContext(Dispatchers.IO) {
            val portable = buildPortable(ctx, snap)
            val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.6"
            val root = JSONObject()
                .put("magic", MAGIC)
                .put("version", 1)
                .put("createdAt", System.currentTimeMillis())
                .put("appVersion", ver)
                .put("platform", "android-tv")
                .put("portable", portable)
                .put("androidPrefsBase64", b64(exportPrefs(ctx).toString().toByteArray(Charsets.UTF_8)))

            // 插件目录原样打包：bundle / storage / cookies
            val pluginsRoot = File(ctx.filesDir, "plugins")
            val pluginFiles = JSONObject()
            for (dir in pluginsRoot.listFiles().orEmpty()) {
                if (!dir.isDirectory) continue
                val files = JSONObject()
                for (f in dir.listFiles().orEmpty()) {
                    if (!f.isFile) continue
                    val cap = if (f.name == "bundle.idjplugin") MAX_FILE else MAX_SMALL
                    if (f.length() > cap) continue
                    runCatching { files.put(f.name, b64(f.readBytes())) }
                }
                if (files.length() > 0) pluginFiles.put(dir.name, files)
            }
            root.put("pluginFiles", pluginFiles)

            // TVBox：状态 + repos + local 附件
            val tvboxFiles = JSONObject()
            val stateFile = File(ctx.filesDir, "tvbox_store_v2.json")
            if (stateFile.isFile && stateFile.length() <= MAX_FILE) {
                tvboxFiles.put("tvbox_store_v2.json", b64(stateFile.readBytes()))
            }
            val tvboxRoot = File(ctx.filesDir, "tvbox")
            for (sub in listOf("repos", "local")) {
                val dir = File(tvboxRoot, sub)
                for (f in dir.listFiles().orEmpty()) {
                    if (!f.isFile || f.length() > MAX_FILE) continue
                    runCatching { tvboxFiles.put("$sub/${f.name}", b64(f.readBytes())) }
                }
            }
            root.put("tvboxFiles", tvboxFiles)

            encode(root.toString().toByteArray(Charsets.UTF_8))
        }
    }

    private class Snapshot(
        val history: List<WatchProgress>,
        val favorites: List<FavEntry>,
        val search: List<String>,
        val cms: List<JSONObject>,
        val subscriptions: List<JSONObject>,
        val plugins: List<app.iduanju.plugin.PluginStore.Installed>,
        val accounts: JSONObject,
    )

    private data class FavEntry(val sid: String, val title: String, val cover: String, val at: Long)

    private fun buildPortable(ctx: Context, snap: Snapshot): JSONObject {
        val out = JSONObject()
        val progArr = JSONArray()
        snap.history.forEach { p ->
            progArr.put(JSONObject()
                .put("sid", p.seriesId)
                .put("title", p.title)
                .put("cover", p.cover)
                .put("epIndex", p.episodeIndex)
                .put("ep", p.episodeNumber)
                .put("sec", p.seconds)
                .put("dur", p.duration)
                .put("updatedAtMs", p.updatedAt)
                .put("epTitle", p.episodeTitle)
                .put("epGroup", p.episodeGroup))
        }
        out.put("progress", progArr)

        val favArr = JSONArray()
        snap.favorites.forEach { f ->
            favArr.put(JSONObject().put("sid", f.sid).put("title", f.title).put("cover", f.cover).put("updatedAtMs", f.at))
        }
        out.put("favorites", favArr)
        out.put("searchHistory", JSONArray(snap.search))
        out.put("cmsSites", JSONArray(snap.cms))
        out.put("pluginSubscriptions", JSONArray(snap.subscriptions))

        // 与手机版互通：便携插件包（bundle 文本 + storage + cookies）
        val pluginsRoot = File(ctx.filesDir, "plugins")
        val bundles = JSONArray()
        snap.plugins.forEach { p ->
            val bundleFile = File(pluginsRoot, "${p.id}/bundle.idjplugin")
            val text = bundleFile.takeIf { it.isFile && it.length() <= MAX_FILE }?.let { runCatching { it.readText() }.getOrNull() }
            if (!text.isNullOrBlank()) {
                val storage = File(pluginsRoot, "${p.id}/storage.json")
                    .takeIf { it.isFile && it.length() <= MAX_SMALL }?.let { runCatching { it.readText() }.getOrNull() }
                val cookies = File(pluginsRoot, "${p.id}/cookies.json")
                    .takeIf { it.isFile && it.length() <= MAX_SMALL }?.let { f -> runCatching { JSONArray(f.readText()) }.getOrNull() }
                bundles.put(JSONObject()
                    .put("id", p.id)
                    .put("enabled", p.enabled)
                    .put("origin", p.origin)
                    .put("bundleText", text)
                    .apply {
                        if (storage != null) put("storageJson", storage)
                        if (cookies != null && cookies.length() > 0) put("cookies", cookies)
                    })
            }
        }
        out.put("pluginBundles", bundles)
        out.put("pluginAccounts", snap.accounts)
        return out
    }

    suspend fun restore(ctx: Context, rawData: ByteArray): RestoreSummary {
        val json = withContext(Dispatchers.IO) { String(decodeArchive(rawData), Charsets.UTF_8) }
        val obj = runCatching { JSONObject(json) }.getOrNull()
            ?: throw IllegalArgumentException("备份文件格式不正确")
        if (obj.optString("magic") != MAGIC) throw IllegalArgumentException("不是 i短剧备份文件")
        val app = IdjApp.instance
        var plugins = 0
        var cmsSites = 0
        var history = 0
        var favorites = 0
        var tvboxRepos = 0

        // 1) 插件文件（bundle / storage / cookies）
        plugins += restorePluginFiles(ctx, obj.optJSONObject("pluginFiles"))
        // 2) 手机版便携插件包
        plugins += restorePortableBundles(ctx, obj.optJSONObject("portable")?.optJSONArray("pluginBundles"))
        // 3) 索引按磁盘重建（保留本机 enabled 状态）
        if (plugins > 0) runCatching { app.plugins.reindexFromDisk() }

        // 4) TVBox
        tvboxRepos = restoreTvBox(ctx, obj.optJSONObject("tvboxFiles"))
        if (tvboxRepos > 0) runCatching { app.tvboxOrNull?.reloadForBackup() }

        // 5) 便携数据
        val portable = obj.optJSONObject("portable")
        if (portable != null) {
            withContext(Dispatchers.Main.immediate) {
                val merged = mergePortable(ctx, app, portable)
                history += merged.history
                favorites += merged.favorites
                cmsSites += mergeCms(app, portable.optJSONArray("cmsSites"))
                app.plugins.mergeSubscriptions(parseSubscriptions(portable.optJSONArray("pluginSubscriptions")))
                portable.optJSONObject("pluginAccounts")?.let { app.pluginAccounts.mergePortableProfiles(it) }
            }
        }
        // 6) Android prefs（老备份 / 手机备份）
        val prefsB64 = obj.optString("androidPrefsBase64", "")
        if (prefsB64.isNotEmpty()) {
            val merged = runCatching { mergePrefs(ctx, JSONObject(String(unb64(prefsB64), Charsets.UTF_8))) }.getOrDefault(0)
            history = maxOf(history, merged)
        }
        // 7) 刷新内存态
        app.library.reloadFromPrefs()
        app.plugins.reloadFromDisk()
        return RestoreSummary(plugins, cmsSites, favorites, history, tvboxRepos)
    }

    // ------------------------------------------------------------------ plugin restore

    private fun restorePluginFiles(ctx: Context, files: JSONObject?): Int {
        if (files == null) return 0
        val root = File(ctx.filesDir, "plugins")
        var n = 0
        val keys = files.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            if (!safeName(id)) continue
            val map = files.optJSONObject(id) ?: continue
            val dir = File(root, id).apply { mkdirs() }
            val names = map.keys()
            while (names.hasNext()) {
                val name = names.next()
                if (!safeName(name)) continue
                val bytes = runCatching { unb64(map.optString(name)) }.getOrNull() ?: continue
                if (bytes.size > MAX_FILE) continue
                if (name == "cookies.json") mergeCookiesFile(File(dir, name), bytes) else writeAtomic(File(dir, name), bytes)
            }
            if (File(dir, "bundle.idjplugin").isFile) n++
        }
        return n
    }

    private fun restorePortableBundles(ctx: Context, arr: JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        val root = File(ctx.filesDir, "plugins")
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val text = o.optString("bundleText")
            if (text.isBlank()) continue
            val manifest = runCatching { PluginBundle.parse(text).manifest }.getOrNull() ?: continue
            val dir = File(root, manifest.id).apply { mkdirs() }
            writeAtomic(File(dir, "bundle.idjplugin"), text.toByteArray(Charsets.UTF_8))
            val storage = o.optString("storageJson")
            if (storage.isNotBlank()) writeAtomic(File(dir, "storage.json"), storage.toByteArray(Charsets.UTF_8))
            o.optJSONArray("cookies")?.let { c ->
                val bytes = c.toString().toByteArray(Charsets.UTF_8)
                if (bytes.size <= MAX_SMALL) mergeCookiesFile(File(dir, "cookies.json"), bytes)
            }
            n++
        }
        return n
    }

    // ------------------------------------------------------------------ tvbox restore

    private fun restoreTvBox(ctx: Context, files: JSONObject?): Int {
        if (files == null) return 0
        val stateFile = File(ctx.filesDir, "tvbox_store_v2.json")
        val incomingB64 = files.optString("tvbox_store_v2.json", "")
        val incoming = incomingB64.takeIf { it.isNotEmpty() }?.let { decodeJson(it) }
        var count = 0

        // 配置文件（repos / local）
        val keys = files.keys()
        while (keys.hasNext()) {
            val rel = keys.next()
            if (rel == "tvbox_store_v2.json") continue
            if (!rel.startsWith("repos/") && !rel.startsWith("local/")) continue
            if (rel.contains("..")) continue
            val bytes = runCatching { unb64(files.optString(rel)) }.getOrNull() ?: continue
            if (bytes.size > MAX_FILE) continue
            val dest = File(File(ctx.filesDir, "tvbox"), rel)
            if (!dest.canonicalPath.startsWith(File(ctx.filesDir, "tvbox").canonicalPath + File.separator)) continue
            writeAtomic(dest, bytes)
        }

        if (incoming != null) {
            val cur = if (stateFile.isFile) runCatching { TVBoxState.fromJSON(JSONObject(stateFile.readText())) }.getOrNull() else null
            val inc = runCatching { TVBoxState.fromJSON(incoming) }.getOrNull()
            if (inc != null) {
                val merged = if (cur == null) inc else {
                    val incRepoIds = inc.repos.map { it.id }.toHashSet()
                    val incDepotIds = inc.depots.map { it.id }.toHashSet()
                    cur.copy(
                        repos = inc.repos + cur.repos.filterNot { it.id in incRepoIds },
                        depots = inc.depots + cur.depots.filterNot { it.id in incDepotIds },
                        favorites = (cur.favorites + inc.favorites).distinct(),
                        lastSite = cur.lastSite + inc.lastSite,
                        lastLive = cur.lastLive + inc.lastLive,
                        aliases = cur.aliases + inc.aliases,
                        unlocked = cur.unlocked + inc.unlocked,
                        active = cur.active.ifEmpty { inc.active },
                    )
                }
                writeAtomic(stateFile, merged.toJSON().toString().toByteArray(Charsets.UTF_8))
                count = merged.repos.size
            }
        }
        return count
    }

    // ------------------------------------------------------------------ portable merge

    private data class PortableMerge(val history: Int = 0, val favorites: Int = 0)

    private fun mergePortable(ctx: Context, app: IdjApp, portable: JSONObject): PortableMerge {
        var addedHistory = 0
        var addedFavorites = 0
        // 历史（LWW）
        val progress = portable.optJSONArray("progress") ?: JSONArray()
        val list = ArrayList<WatchProgress>()
        for (i in 0 until progress.length()) {
            val o = progress.optJSONObject(i) ?: continue
            val sid = o.optString("sid")
            if (sid.isEmpty()) continue
            val upd = o.optLong("updatedAtMs", o.optLong("at", 0L)).let {
                if (it in 1..99_999_999_999L) it * 1000L else it
            }.takeIf { it > 0 } ?: System.currentTimeMillis()
            list += WatchProgress(
                seriesId = sid,
                title = o.optString("title").ifEmpty { sid },
                cover = o.optString("cover"),
                episodeIndex = o.optInt("epIndex", o.optInt("idx", 0)).coerceAtLeast(0),
                episodeNumber = o.optInt("ep", 1).coerceAtLeast(1),
                seconds = o.optDouble("sec", 0.0),
                duration = o.optDouble("dur", 0.0),
                updatedAt = upd,
                episodeTitle = o.optString("epTitle"),
                episodeGroup = o.optString("epGroup"),
            )
        }
        if (list.isNotEmpty()) {
            val cur = app.library.history.associateBy { it.seriesId }
            for (p in list) {
                val old = cur[p.seriesId]
                if (old == null || p.updatedAt > old.updatedAt) addedHistory++
            }
            app.library.mergeCloudWatchHistory(list)
        }

        val favs = portable.optJSONArray("favorites") ?: JSONArray()
        val favList = ArrayList<Triple<String, Pair<String, String>, Long>>()
        for (i in 0 until favs.length()) {
            val o = favs.optJSONObject(i) ?: continue
            val sid = o.optString("sid")
            if (sid.isEmpty()) continue
            val ts = o.optLong("updatedAtMs", System.currentTimeMillis()).let {
                if (it in 1..99_999_999_999L) it * 1000L else it
            }
            favList += Triple(sid, o.optString("title") to o.optString("cover"), ts)
        }
        if (favList.isNotEmpty()) {
            for ((sid, _, at) in favList) {
                val old = app.library.favorites[sid]
                if (old == null || at > old.third) addedFavorites++
            }
            app.library.mergeCloudFavorites(favList)
        }

        val search = portable.optJSONArray("searchHistory") ?: JSONArray()
        for (i in search.length() - 1 downTo 0) {
            val q = search.optString(i).trim()
            if (q.isNotEmpty() && q !in app.library.searchHistory) app.library.searchHistory.add(0, q)
        }
        while (app.library.searchHistory.size > 20) app.library.searchHistory.removeAt(20)
        return PortableMerge(addedHistory, addedFavorites)
    }

    private fun mergeCms(app: IdjApp, arr: JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        val sites = ArrayList<CMSSite>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            runCatching { CMSSite.fromJSON(o) }.getOrNull()?.let { sites += it }
        }
        return app.cms.mergeSites(sites)
    }

    private fun parseSubscriptions(arr: JSONArray?): List<PluginSubscription> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { runCatching { PluginSubscription.fromJSON(it) }.getOrNull() }
        }
    }

    // ------------------------------------------------------------------ prefs

    private fun exportPrefs(ctx: Context): JSONObject {
        val out = JSONObject()
        for (name in BACKUP_PREFS) {
            val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
            val entries = JSONObject()
            for ((k, v) in sp.all) {
                if (k in PROTECTED_KEYS) continue
                when (v) {
                    is Boolean -> entries.put(k, JSONObject().put("t", "b").put("v", v))
                    is Int -> entries.put(k, JSONObject().put("t", "i").put("v", v))
                    is Long -> entries.put(k, JSONObject().put("t", "l").put("v", v))
                    is Float -> entries.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                    is String -> if (v.length <= 20_000) entries.put(k, JSONObject().put("t", "s").put("v", v))
                }
            }
            out.put(name, entries)
        }
        return out
    }

    private fun mergePrefs(ctx: Context, all: JSONObject): Int {
        var history = 0
        for (name in BACKUP_PREFS) {
            val incoming = all.optJSONObject(name) ?: continue
            val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
            val ed = sp.edit()
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in PROTECTED_KEYS) continue
                val entry = incoming.optJSONObject(k) ?: continue
                when (entry.optString("t")) {
                    "b" -> ed.putBoolean(k, entry.optBoolean("v"))
                    "i" -> ed.putInt(k, entry.optInt("v"))
                    "l" -> {
                        val v = entry.optLong("v")
                        ed.putLong(k, if (k.endsWith(".updatedAt")) maxOf(v, sp.getLong(k, 0L)) else v)
                    }
                    "f" -> ed.putFloat(k, entry.optDouble("v").toFloat())
                    "s" -> ed.putString(k, entry.optString("v"))
                }
            }
            ed.apply()
            if (name == "library") {
                history = mergeLibraryPrefs(ctx, incoming)
            }
        }
        return history
    }

    /** 手机备份的 library prefs：history / fav 按 sid 取 updatedAt 更新者。 */
    private fun mergeLibraryPrefs(ctx: Context, incoming: JSONObject): Int {
        val sp = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)
        val incHist = incoming.optJSONObject("history")?.optString("v", "") ?: return 0
        if (incHist.isBlank()) return 0
        val cur = runCatching { JSONArray(sp.getString("history", "[]")) }.getOrDefault(JSONArray())
        val byId = LinkedHashMap<String, JSONObject>()
        fun absorb(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sid = o.optString("sid"); if (sid.isEmpty()) continue
                val prev = byId[sid]
                if (prev == null || o.optLong("at") >= prev.optLong("at")) byId[sid] = o
            }
        }
        absorb(cur)
        runCatching { absorb(JSONArray(incHist)) }
        val merged = JSONArray()
        byId.values.sortedByDescending { it.optLong("at") }.take(200).forEach { merged.put(it) }
        val incFav = incoming.optJSONObject("fav")?.optString("v", "")
        val fav = runCatching { JSONObject(sp.getString("fav", "{}")) }.getOrDefault(JSONObject())
        if (!incFav.isNullOrBlank()) {
            runCatching {
                val o = JSONObject(incFav)
                for (k in o.keys()) {
                    val inc = o.optJSONObject(k) ?: continue
                    val curFav = fav.optJSONObject(k)
                    if (curFav == null || inc.optLong("at") > curFav.optLong("at")) fav.put(k, inc)
                }
            }
        }
        sp.edit().putString("history", merged.toString()).putString("fav", fav.toString()).apply()
        return byId.size
    }

    // ------------------------------------------------------------------ helpers

    private fun mergeCookiesFile(dest: File, incomingBytes: ByteArray) {
        val inc = runCatching { JSONArray(String(incomingBytes, Charsets.UTF_8)) }.getOrNull() ?: return
        val cur = runCatching { JSONArray(dest.readText()) }.getOrDefault(JSONArray())
        val byKey = LinkedHashMap<String, JSONObject>()
        fun absorb(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim(); val domain = o.optString("domain").trim().lowercase()
                if (name.isEmpty() || domain.isEmpty()) continue
                val key = "$name|$domain|${o.optString("path", "/")}"
                val prev = byKey[key]
                if (prev == null || o.optLong("expiresMs") > prev.optLong("expiresMs")) byKey[key] = o
            }
        }
        absorb(cur)
        absorb(inc)
        val out = JSONArray()
        val now = System.currentTimeMillis()
        for (o in byKey.values) if (o.optLong("expiresMs", now + 1) > now) out.put(o)
        writeAtomic(dest, out.toString().toByteArray(Charsets.UTF_8))
    }

    private fun decodeJson(b64: String): JSONObject? = runCatching {
        LenientJson.objectOrNull(String(unb64(b64), Charsets.UTF_8))
    }.getOrNull()

    private fun encode(json: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(json); deflater.finish()
        val out = ByteArrayOutputStream(json.size / 2 + 64)
        out.write(BINARY_HEADER)
        val buf = ByteArray(8192)
        while (!deflater.finished()) { val n = deflater.deflate(buf); if (n > 0) out.write(buf, 0, n) }
        deflater.end()
        return out.toByteArray()
    }

    private fun decodeArchive(raw: ByteArray): ByteArray {
        if (raw.size < BINARY_HEADER.size) throw IllegalArgumentException("备份文件为空或已损坏")
        val payload = raw.copyOfRange(BINARY_HEADER.size, raw.size)
        inflate(payload, nowrap = true)?.let { return it }
        inflate(payload, nowrap = false)?.let { return it }
        throw IllegalArgumentException("备份文件已损坏（解压失败）")
    }

    private fun inflate(payload: ByteArray, nowrap: Boolean): ByteArray? = runCatching {
        val inflater = Inflater(nowrap)
        inflater.setInput(payload)
        val out = ByteArrayOutputStream(payload.size * 2 + 64)
        val buf = ByteArray(8192)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) { if (inflater.needsInput() || inflater.needsDictionary()) break } else out.write(buf, 0, n)
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.DEFAULT)

    private fun writeAtomic(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) { dest.delete(); tmp.renameTo(dest) }
    }

    private fun safeName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 100 && !name.contains('/') && !name.contains('\\') && name != "." && name != ".."

    private val PROTECTED_KEYS = setOf(
        "stv.plugins.index", "stv.plugins.subscriptions", "stv.cms.sites",
        // 插件账号资料由 portable.pluginAccounts 合并，prefs 里的整包会覆盖本机独有账号。
        "stv.plugin.account.profiles",
        "history", "fav", "search", "historyMeta", "favMeta", "searchMeta",
    )

    fun defaultFileName(): String =
        "i短剧备份-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + "." + FILE_EXTENSION
}
