package app.iduanju.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import app.iduanju.core.plugin.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Installed idj1 plugins (iOS PluginStore): files/plugins/<id>/{bundle.idjplugin,storage.json}; index in prefs. */
class PluginStore(private val ctx: Context,
    // Injectable only as an app-code dependency for deterministic native storage tests.
    // Production callers keep the HTTPS/NetGuard/capped downloader below.
    private val subscriptionLoader: (String) -> String = { download(it) },
    /** TV 端启用「小说 / 音乐 / 漫画订阅屏蔽」；手机 / 平板保持原有安装入口。 */
    private val tvMode: Boolean = false,
) {
    data class Installed(val id: String, val name: String, val type: String, val adult: Boolean, val version: String, val enabled: Boolean, val origin: String) {
        fun toJSON() = JSONObject().put("id", id).put("name", name).put("type", type).put("adult", adult).put("version", version).put("enabled", enabled).put("origin", origin)
        companion object { fun of(o: JSONObject) = Installed(o.optString("id"), o.optString("name"), o.optString("type"), o.optBoolean("adult"), o.optString("version"), o.optBoolean("enabled", true), o.optString("origin")) }
    }

    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)
    private val root = File(ctx.filesDir, "plugins")
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    val plugins = mutableStateListOf<Installed>()
    private val live = HashMap<String, PluginVideo>()
    /** Parsed manifests by plugin id: picture policy checks must not spin up a QuickJS instance. */
    private val manifests = java.util.concurrent.ConcurrentHashMap<String, PluginManifest>()
    /** Static capability set (manifest + exported function names) — never creates QuickJS. */
    private val caps = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    val logs = HashMap<String, ArrayDeque<String>>()

    init { try { val a = JSONArray(sp.getString(KEY, "[]")); for (i in 0 until a.length()) plugins.add(Installed.of(a.getJSONObject(i))) } catch (_: Exception) {} }
    private fun save() { sp.edit().putString(KEY, JSONArray(plugins.map { it.toJSON() }).toString()).apply() }

    fun log(id: String, m: String) {
        android.util.Log.i("idj-plugin", "[$id] $m")
        synchronized(logs) { val q = logs.getOrPut(id) { ArrayDeque() }; q.addLast(m); while (q.size > 200) q.removeFirst() }
    }

    /**
     * Compose 的 SnapshotStateList 只能在主线程读写。安装 / 自动更新 / 重载都可能在 IO 线程触发，
     * 这里把「状态变更」统一切回主线程，网络与文件 IO 仍留在调用线程，避免卡住首帧。
     */
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        mainHandler.post {
            result = runCatching(block)
            latch.countDown()
        }
        if (!latch.await(30, TimeUnit.SECONDS)) throw IllegalStateException("主线程繁忙，插件状态更新超时")
        @Suppress("UNCHECKED_CAST")
        return (result ?: throw IllegalStateException("插件状态更新失败")).getOrThrow()
    }

    /** Validates + test-loads in a fresh engine before saving (a broken plugin never gets installed). */
    fun install(text: String, origin: String = "manual"): Installed {
        val b = PluginBundle.parse(text)
        val dir = File(root, b.manifest.id)
        val probe = PluginInstance(b, PluginHost(b.manifest, dir, log = { log(b.manifest.id, it) }), ::QuickJSEngine)
        probe.close()
        dir.mkdirs(); File(dir, "bundle.idjplugin").writeText(text)
        manifests.remove(b.manifest.id)
        caps.remove(b.manifest.id)
        synchronized(live) { live.remove(b.manifest.id)?.inst?.close() }
        val m = b.manifest
        return onMain {
            val rec = Installed(m.id, m.name, m.typeRaw, m.adult, m.version, plugins.firstOrNull { it.id == m.id }?.enabled ?: true, origin)
            val i = plugins.indexOfFirst { it.id == m.id }
            if (i >= 0) plugins[i] = rec else plugins.add(rec)
            save(); log(m.id, "✓ 已安装 ${m.name} ${m.version}")
            rec
        }
    }

    fun remove(id: String) {
        manifests.remove(id)
        caps.remove(id)
        synchronized(live) { live.remove(id)?.inst?.close() }
        File(root, id).deleteRecursively()
        onMain { plugins.removeAll { it.id == id }; save() }
        runCatching { app.iduanju.IdjApp.instance.pluginAccounts.onPluginRemoved(id) }
    }

    fun setEnabled(id: String, on: Boolean) = onMain {
        val i = plugins.indexOfFirst { it.id == id }; if (i >= 0) { plugins[i] = plugins[i].copy(enabled = on); save() }
    }

    fun visible(adultUnlocked: Boolean) = plugins.filter { it.enabled && (!it.adult || adultUnlocked) }

    /** 订阅条目 / 推荐插件是否展示安装入口（TV 端过滤小说 / 音乐 / 漫画）。 */
    fun entryVisible(type: String?, name: String? = null, id: String? = null): Boolean =
        !tvMode || subscriptionEntryVisible(type, name, id)

    /** 重载插件运行时：关闭所有 QuickJS 实例，再从磁盘重新读取已安装列表与订阅列表（不联网）。 */
    fun reloadFromDisk() = onMain {
        manifests.clear()
        caps.clear()
        synchronized(live) { live.values.forEach { runCatching { it.inst.close() } }; live.clear() }
        synchronized(logs) { logs.clear() }
        plugins.clear()
        runCatching {
            val a = JSONArray(sp.getString(KEY, "[]"))
            for (i in 0 until a.length()) plugins.add(Installed.of(a.getJSONObject(i)))
        }
        subscriptions.clear()
        runCatching {
            val a = JSONArray(sp.getString(SUBS, "[]"))
            for (i in 0 until a.length()) subscriptions.add(PluginSubscription.fromJSON(a.getJSONObject(i)))
        }
    }

    /** Loaded video/shortdrama provider (lazily creates the QuickJS instance on the caller's IO thread). */
    fun video(id: String): PluginVideo = synchronized(live) {
        live[id]?.takeIf { it.inst.broken == null }?.let { return it }
        val text = File(root, "$id/bundle.idjplugin").takeIf { it.exists() }?.readText() ?: throw PluginException("E_INTERNAL", "插件未安装")
        val b = PluginBundle.parse(text)
        val host = PluginHost(b.manifest, File(root, id), log = { log(id, it) }).apply {
            onVerifyRequired = { url ->
                app.iduanju.ui.components.SiteVerifyHost.requestUserVerificationBlocking(b.manifest.name, url) { rawCookies, ua ->
                    importCookies(url, rawCookies)
                    if (ua.isNotBlank()) learnedUA = ua
                }
            }
        }
        val v = PluginVideo(PluginInstance(b, host, ::QuickJSEngine))
        live[id] = v; v
    }

    /** Comic plugin as a manga provider (shares the QuickJS instance with [video]). */
    fun comic(id: String): app.iduanju.core.plugin.PluginComic {
        val v = video(id); val m = v.inst.bundle.manifest
        return app.iduanju.core.plugin.PluginComic(v.inst, m.name, m.description ?: "JS 插件")
    }
    /** Media allow-list for idjimg:// refs (manifest media + http domains); null when the plugin is missing or disabled. */
    fun mediaPolicy(id: String): app.iduanju.core.plugin.DomainPolicy? {
        if (plugins.none { it.id == id && it.enabled }) return null
        return manifestOf(id)?.let { app.iduanju.core.plugin.DomainPolicy(it.mediaDomains + it.httpDomains) }
    }

    /** Kept as the read-only manifest path used by the cover policy (never creates QuickJS). */
    private fun manifestOf(id: String): PluginManifest? = manifest(id)

    /** Reads only the manifest from the bundle file (no QuickJS); the cover fetcher calls this per image. */
    fun manifest(id: String): PluginManifest? {
        manifests[id]?.let { return it }
        val text = File(root, "$id/bundle.idjplugin").takeIf { it.exists() }?.readText() ?: return null
        val m = runCatching { PluginBundle.parse(text).manifest }.getOrNull() ?: return null
        manifests[id] = m
        return m
    }

    /**
     * 静态能力探测：manifest.capabilities + 入口源码里导出的可选方法名。
     * 只读文件，不创建 QuickJS，可在主线程 / 图片策略里安全调用。
     */
    fun hasCapability(id: String, cap: String): Boolean = cap in (caps[id] ?: detectCaps(id))

    private fun detectCaps(id: String): Set<String> = runCatching {
        val text = File(root, "$id/bundle.idjplugin").takeIf { it.isFile }?.readText() ?: return emptySet()
        val b = PluginBundle.parse(text)
        manifests[id] = b.manifest
        val out = HashSet<String>(b.manifest.capabilities)
        for (name in KNOWN_OPTIONAL_EXPORTS) {
            if (Regex("""(?:async\s+)?$name\s*(?:\(|:)""").containsMatchIn(b.source)) out.add(name)
        }
        out.also { caps[id] = it }
    }.getOrDefault(emptySet())

    /** 已安装且声明 permissions.login 的插件（电视端账号入口用）。 */
    fun loginPlugins(): List<Installed> = plugins.filter {
        manifest(it.id)?.login == true && (!tvMode || subscriptionEntryVisible(it.type, it.name, it.id))
    }

    /**
     * 音乐类 idj1 插件（type = "music"）。
     * 电视端不在通用插件管理里展示音乐订阅，但「音乐 → 音源设置」需要能枚举它们。
     */
    fun musicPlugins(capability: String? = null): List<Installed> = plugins.filter {
        it.enabled && it.type == "music" && (capability == null || hasCapability(it.id, capability))
    }

    /** 插件额外放行域名。TV 端没有域名回补流程，返回空列表即保持既有 DomainPolicy 行为。 */
    fun extraDomains(id: String): List<String> = emptyList()

    fun importWebCookies(id: String, url: String, rawCookies: String, ua: String = "") {
        val v = runCatching { video(id) }.getOrNull() ?: return
        v.inst.host.importCookies(url, rawCookies)
        if (ua.isNotBlank()) v.inst.host.learnedUA = ua
        log(id, "已从登录/验证页同步 Cookie")
    }

    fun clearCookies(id: String) {
        synchronized(live) { live[id]?.inst?.host?.clearCookies() }
        runCatching { File(root, "$id/cookies.json").delete() }
    }

    /** 手动 Cookie（`k=v; k2=v2` 或 Cookie-Editor JSON）写入插件独立 Cookie 罐。 */
    fun importManualCookies(id: String, rawCookie: String): Int {
        val trimmed = rawCookie.trim()
        if (trimmed.isEmpty()) return 0
        val v = runCatching { video(id) }.getOrNull() ?: return 0
        val m = v.m
        val hosts = linkedSetOf<String>()
        m.loginUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { lu ->
            runCatching { java.net.URI(lu).host?.lowercase() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { hosts += it }
        }
        for (d in m.httpDomains) {
            val clean = d.trim().lowercase().removePrefix("*.").trimStart('.')
            if (clean.isNotEmpty()) hosts += clean
        }
        for (rule in m.cookieShare) {
            val from = rule.from.trim().lowercase().removePrefix("*.").trimStart('.')
            if (from.isNotEmpty()) hosts += from
            for (t in rule.to) {
                val tc = t.trim().lowercase().removePrefix("*.").trimStart('.')
                if (tc.isNotEmpty()) hosts += tc
            }
        }
        if (hosts.isEmpty()) return 0
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                v.inst.host.importCookiesJson(arr)
                val pairs = buildString {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val k = o.optString("name").trim(); val vl = o.optString("value").trim()
                        if (k.isNotEmpty()) { if (isNotEmpty()) append("; "); append("$k=$vl") }
                    }
                }
                if (pairs.isNotEmpty()) for (h in hosts) v.inst.host.importCookies("https://$h/", pairs)
                log(id, "已手动导入 ${arr.length()} 条登录 Cookie")
                return arr.length()
            }
        }
        val normalized = trimmed.replace("\r\n", ";").replace("\n", ";")
        val skipKeys = setOf("path", "domain", "expires", "max-age", "samesite", "secure", "httponly")
        val pairs = normalized.split(';').mapNotNull { seg ->
            val s = seg.trim(); val eq = s.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val k = s.substring(0, eq).trim(); val vl = s.substring(eq + 1).trim()
            if (k.isEmpty() || k.lowercase() in skipKeys) null else "$k=$vl"
        }
        if (pairs.isEmpty()) return 0
        val header = pairs.joinToString("; ")
        for (h in hosts) v.inst.host.importCookies("https://$h/", header)
        log(id, "已导入 ${pairs.size} 条登录 Cookie（覆盖 ${hosts.size} 个授权域）")
        return pairs.size
    }

    // MARK: subscriptions (iOS PluginStore.subscriptions, key stv.plugins.subscriptions)
    val subscriptions = mutableStateListOf<PluginSubscription>().also { l ->
        runCatching { val a = JSONArray(sp.getString(SUBS, "[]")); for (i in 0 until a.length()) l.add(PluginSubscription.fromJSON(a.getJSONObject(i))) }
    }
    private fun saveSubs() { sp.edit().putString(SUBS, JSONArray(subscriptions.map { it.toJSON() }).toString()).apply() }
    fun addSubscription(url: String): PluginSubscription {
        val u = url.trim()
        val sub = PluginSubscription.apply(subscriptionLoader(u), u)
        return onMain { subscriptions.removeAll { it.url == u }; subscriptions.add(sub); saveSubs(); sub }
    }
    fun refreshSubscriptions() {
        val snapshot = onMain { subscriptions.toList() }
        val fresh = snapshot.map { s ->
            s.url to runCatching { PluginSubscription.apply(subscriptionLoader(s.url), s.url) }
                .getOrElse { s.copy(error = (it as? PluginException)?.friendly ?: it.message) }
        }
        onMain {
            for ((url, f) in fresh) {
                val i = subscriptions.indexOfFirst { it.url == url }
                if (i >= 0) subscriptions[i] = f
            }
            saveSubs()
        }
    }
    fun removeSubscription(url: String) = onMain { subscriptions.removeAll { it.url == url }; saveSubs() }

    /** 备份恢复：按 url 覆盖合并订阅（不联网）。 */
    fun mergeSubscriptions(items: List<PluginSubscription>): Int {
        if (items.isEmpty()) return 0
        return onMain {
            var n = 0
            for (s in items) {
                val i = subscriptions.indexOfFirst { it.url == s.url }
                if (i >= 0) subscriptions[i] = s else subscriptions.add(s)
                n++
            }
            saveSubs(); n
        }
    }

    /**
     * 按磁盘目录重建已安装索引（备份恢复后调用；只解析 manifest，不创建 QuickJS）。
     * 已存在的插件保留 enabled / origin。
     */
    fun reindexFromDisk(origin: String = "备份恢复"): Int {
        val prev = onMain { plugins.associateBy { it.id } }
        val found = ArrayList<Installed>()
        for (dir in root.listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            val f = File(dir, "bundle.idjplugin")
            if (!f.isFile) continue
            val m = runCatching { PluginBundle.parse(f.readText()).manifest }.getOrNull() ?: continue
            val old = prev[m.id]
            found += Installed(m.id, m.name, m.typeRaw, m.adult, m.version, old?.enabled ?: true, old?.origin ?: origin)
        }
        onMain {
            plugins.clear()
            plugins.addAll(found)
            save()
        }
        return found.size
    }

    /**
     * 启动时自动检查订阅并更新「已安装」的插件（不自动安装新插件）。
     * 只拉取与版本比较，失败保留旧版本；小说 / 音乐 / 漫画类订阅条目在电视端跳过。
     * 返回更新的插件数量；已有更新任务在跑时返回 -1。
     */
    private val autoUpdating = AtomicBoolean(false)
    fun autoUpdateInstalledFromSubscriptions(): Int {
        if (!autoUpdating.compareAndSet(false, true)) return -1
        try {
            val snapshot = onMain { subscriptions.toList() }
            if (snapshot.isEmpty()) return 0
            val installed = onMain { plugins.associate { it.id to it.version } }
            val freshSubs = ArrayList<Pair<String, PluginSubscription>>(snapshot.size)
            val pending = ArrayList<Pair<String, String>>()
            for (s in snapshot) {
                val fresh = runCatching { PluginSubscription.apply(subscriptionLoader(s.url), s.url) }
                    .getOrElse { s.copy(error = (it as? PluginException)?.friendly ?: it.message) }
                freshSubs += s.url to fresh
                if (fresh.error != null) continue
                for (e in fresh.plugins) {
                    if (!entryVisible(e.type, e.name, e.id)) continue
                    val current = installed[e.id] ?: continue                          // 只更新已安装
                    val v = e.version
                    if (v != null && PluginManifest.compare(v, current) > 0) pending += e.manifest to s.url
                }
            }
            // 先把订阅列表更新回主线程，再逐个安装；安装内部会再次切主线程写状态。
            onMain {
                for ((url, f) in freshSubs) {
                    val i = subscriptions.indexOfFirst { it.url == url }
                    if (i >= 0) subscriptions[i] = f
                }
                saveSubs()
            }
            var updated = 0
            for ((manifestUrl, subUrl) in pending) {
                val bundle = runCatching { downloadBundle(manifestUrl) }.getOrNull() ?: continue
                runCatching { install(bundle, "订阅更新：" + subUrl); updated++ }
            }
            return updated
        } finally {
            autoUpdating.set(false)
        }
    }

    /**
     * 只更新「音乐类」idj1 插件订阅（电视音乐页的订阅管理专用）。
     *
     * 与 [autoUpdateInstalledFromSubscriptions] 共用同一把锁与同一套「只更新已安装」规则，
     * 区别只在过滤条件：这里只处理 `type == "music"` 的订阅条目，不碰视频 / 漫画订阅。
     * 返回实际更新的插件数量；已有更新任务在跑时返回 -1。
     */
    fun autoUpdateMusicPlugins(): Int {
        if (!autoUpdating.compareAndSet(false, true)) return -1
        try {
            val snapshot = onMain { subscriptions.toList() }
            if (snapshot.isEmpty()) return 0
            val installed = onMain { plugins.associate { it.id to it.version } }
            val freshSubs = ArrayList<Pair<String, PluginSubscription>>(snapshot.size)
            val pending = ArrayList<String>()
            for (s in snapshot) {
                val fresh = runCatching { PluginSubscription.apply(subscriptionLoader(s.url), s.url) }
                    .getOrElse { s.copy(error = (it as? PluginException)?.friendly ?: it.message) }
                freshSubs += s.url to fresh
                if (fresh.error != null) continue
                for (e in fresh.plugins) {
                    if (e.type?.trim()?.lowercase() != "music") continue
                    val current = installed[e.id] ?: continue
                    val v = e.version
                    if (v != null && PluginManifest.compare(v, current) > 0) pending += e.manifest
                }
            }
            onMain {
                for ((url, f) in freshSubs) {
                    val i = subscriptions.indexOfFirst { it.url == url }
                    if (i >= 0) subscriptions[i] = f
                }
                saveSubs()
            }
            var updated = 0
            for (manifestUrl in pending) {
                val bundle = runCatching { downloadBundle(manifestUrl) }.getOrNull() ?: continue
                runCatching { install(bundle, "音乐订阅更新"); updated++ }
            }
            return updated
        } finally {
            autoUpdating.set(false)
        }
    }

    /** 启动后延迟执行，低优先级后台线程；不阻塞首帧，也不和首屏请求抢线程。 */
    fun scheduleAutoUpdateOnStart() {
        // 不读 Compose 状态（TV 初始化线程上构造）：直接看持久化数据是否为空。
        val raw = sp.getString(SUBS, "[]") ?: "[]"
        if (raw.isBlank() || raw == "[]") return
        // P2-C：低端盒子多等一会再拉订阅，避开用户刚进首页时的海报与列表请求。
        val tier = app.iduanju.performance.DevicePerformanceProfile.current(ctx).tier
        val delayMs = when (tier) {
            app.iduanju.performance.DevicePerformanceProfile.Tier.LOW -> 45_000L
            app.iduanju.performance.DevicePerformanceProfile.Tier.MEDIUM -> 30_000L
            else -> 20_000L
        }
        Thread({
            // 首帧 / 首屏请求之后再检查：自动更新是后台任务，不该和启动抢带宽与 CPU。
            try { Thread.sleep(delayMs) } catch (_: InterruptedException) { return@Thread }
            runCatching { autoUpdateInstalledFromSubscriptions() }
        }, "idj-plugin-autoupdate").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    sealed class Pasted {
        data class Plugin(val rec: Installed) : Pasted()
        data class Subscription(val sub: PluginSubscription) : Pasted()
        /** A TVBox config (its text, or its address so relative paths resolve): the TVBox store imports the whole of it. */
        data class TVBox(val source: String) : Pasted()
    }
    /** iOS PluginInstaller.interpret: an https manifest / .idjplugin / subscription / M3U URL, or a pasted bundle or M3U. Blocking. */
    fun interpret(text: String, origin: String? = null, name: String? = null): Pasted {
        val t = text.trim()
        if (M3UImport.isChannelList(t)) return Pasted.Plugin(installM3U(t, null, name, origin ?: "paste"))
        if (!t.startsWith("https://") && !t.startsWith("http://")) {
            if (isTVBox(t)) return Pasted.TVBox(t)
            return Pasted.Plugin(install(t, origin ?: "paste"))
        }
        val body = download(t)
        if (M3UImport.isChannelList(body)) return Pasted.Plugin(installM3U(body, t, name, origin ?: t))
        if (isTVBox(body)) return Pasted.TVBox(t)
        val o = runCatching { JSONObject(body) }.getOrNull() ?: throw PluginException("E_INSTALL", "这个链接不是插件 manifest / .idjplugin / 订阅列表 / M3U")
        return when {
            PluginSubscription.isSubscription(o) -> Pasted.Subscription(addSubscription(t))
            o.has("manifest") -> Pasted.Plugin(install(body, origin ?: t))
            o.has("schema") -> {
                val entry = o.optString("entry")
                if (!Regex("^[A-Za-z0-9_-]+\\.js$").matches(entry)) throw PluginException("E_INSTALL", "entry 地址无效")
                val js = download(java.net.URI(t).resolve(entry).toString())
                Pasted.Plugin(install(PluginSubscription.bundleFromManifest(body, js), origin ?: t))
            }
            else -> throw PluginException("E_INSTALL", "这个链接不是插件 manifest / .idjplugin / 订阅列表")
        }
    }

    /**
     * 只做下载与 bundle 组装，不改任何状态，可在 IO 线程安全调用。
     * 订阅里的 manifest 是「裸 manifest + entry.js」或完整 .idjplugin 两种形态。
     */
    private fun downloadBundle(text: String): String {
        val t = text.trim()
        if (!t.startsWith("https://") && !t.startsWith("http://")) return t
        val body = download(t)
        val o = runCatching { JSONObject(body) }.getOrNull()
            ?: throw PluginException("E_INSTALL", "订阅条目不是合法 JSON")
        return when {
            o.has("manifest") -> body
            o.has("schema") -> {
                val entry = o.optString("entry")
                if (!Regex("^[A-Za-z0-9_-]+\\.js$").matches(entry)) throw PluginException("E_INSTALL", "entry 地址无效")
                val js = download(java.net.URI(t).resolve(entry).toString())
                PluginSubscription.bundleFromManifest(body, js)
            }
            else -> throw PluginException("E_INSTALL", "订阅条目不是 idj1 manifest")
        }
    }

    /** Comments, trailing commas and bare keys are normal in these configs. */
    private fun isTVBox(text: String): Boolean {
        val o = app.iduanju.core.tvbox.LenientJson.objectOrNull(text) ?: return false
        return o.has("sites") || o.has("spider") || o.has("lives") || o.has("storeHouse")
    }

    /** A reviewed M3U channel list becomes a static video plugin, under the same rules as scripts/source-compat/m3u_to_idj.py. */
    private fun installM3U(text: String, url: String?, name: String?, origin: String): Installed {
        val channels = try { M3UImport.parse(text, url) } catch (e: M3UImport.Rejected) { throw PluginException("E_INSTALL", "M3U 导入失败：${e.message}") }
        val title = name?.trim()?.takeIf { it.isNotEmpty() } ?: url?.let(M3UImport::nameFromUrl) ?: "M3U 频道列表"
        return install(M3UImport.bundle(channels, title, M3UImport.importId(url ?: text), author = "M3U 导入"), origin)
    }

    /** iOS bundles adult comic plugins under 推荐插件 (never auto-installed). */
    fun bundled(): List<String> = runCatching { ctx.assets.list("plugins")?.filter { it.endsWith(".idjplugin") }?.sorted() ?: emptyList() }.getOrDefault(emptyList())
    fun bundledText(name: String): String = ctx.assets.open("plugins/$name").use { it.readBytes().toString(Charsets.UTF_8) }
    /** (file, manifest) for 推荐插件; unparsable files are skipped. */
    fun bundledManifests(): List<Pair<String, PluginManifest>> = bundled().mapNotNull { f -> runCatching { f to PluginBundle.parse(bundledText(f)).manifest }.getOrNull() }

    companion object {
        const val KEY = "stv.plugins.index"
        const val SUBS = "stv.plugins.subscriptions"
        /** 可选导出：静态探测用，避免为能力判断创建 QuickJS。 */
        private val KNOWN_OPTIONAL_EXPORTS = listOf(
            "danmaku", "filterPanel", "peopleRank", "person", "suggestions",
            "authQrStart", "authQrPoll",
            "accountProfile", "accountLogout", "accountHistory", "accountReportProgress",
            "accountFavorites", "accountSetFavorite",
        )
        /** 电视端屏蔽的订阅插件类型：小说 / 音乐 / 漫画（不在插件管理里展示安装入口）。 */
        private val HIDDEN_SUBSCRIPTION_TYPES = setOf("novel", "music", "comic", "book", "audio", "rss")
        private val HIDDEN_NAME_HINTS = listOf("小说", "聽書", "听书", "音乐", "音樂", "漫画", "漫畫")
        private val HIDDEN_NAME_WORDS = Regex("(?i)(?:^|[^a-z])(novel|music|comic|manga|audio|book|rss)(?:[^a-z]|$)")
        private val HIDDEN_ID_WORDS = Regex("(?i)(?:^|[._-])(novel|music|comic|manga|audio|book|rss)(?:[._-]|$)")
        /**
         * 订阅条目 / 推荐插件是否应展示安装入口。
         * 有显式 type 时以 type 为准；老订阅没有 type 时用名称 / id 关键字兜底。
         */
        fun subscriptionEntryVisible(type: String?, name: String? = null, id: String? = null): Boolean {
            val t = type?.trim()?.lowercase()
            if (!t.isNullOrEmpty()) return t !in HIDDEN_SUBSCRIPTION_TYPES
            val n = name.orEmpty()
            if (HIDDEN_NAME_HINTS.any { n.contains(it) }) return false
            return !HIDDEN_NAME_WORDS.containsMatchIn(n) && !HIDDEN_ID_WORDS.containsMatchIn(id.orEmpty())
        }
        private val http = okhttp3.OkHttpClient.Builder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()

        fun checkedDownloadURL(value:String):okhttp3.HttpUrl {
            val u=value.toHttpUrlOrNull()?:throw PluginException("E_INSTALL","插件地址无效")
            if(u.scheme!="https"||u.username.isNotEmpty()||u.password.isNotEmpty()||u.port!=443||app.iduanju.core.util.NetGuard.isIPLiteral(u.host))throw PluginException("E_INSTALL","插件/订阅地址只支持无凭证的 HTTPS 公网域名和443端口")
            return u
        }
        /** Validate every redirect BEFORE fetching it; no implicit HTTPS downgrade or private target. */
        fun download(url:String):String {
            var next=url
            for(hop in 0..5){
                val u=checkedDownloadURL(next)
                if(app.iduanju.core.util.NetGuard.resolvesToBlocked(u.host))throw PluginException("E_INSTALL","插件/订阅地址解析到本机或内网，已拦截")
                http.newCall(okhttp3.Request.Builder().url(u).build()).execute().use{r->
                    val location=r.header("Location")
                    if(r.code in listOf(301,302,303,307,308)&&location!=null){
                        if(hop==5)throw PluginException("E_INSTALL","插件跳转过多")
                        next=u.resolve(location)?.toString()?:throw PluginException("E_INSTALL","跳转地址无效")
                    }else{
                        if(!r.isSuccessful)throw PluginException("E_INSTALL","下载失败 HTTP ${r.code}")
                        val b=r.body?.byteStream()?.use{PluginHost.readCapped(it,(2 shl 20)+1)}?:ByteArray(0)
                        if(b.size>2 shl 20)throw PluginException("E_INSTALL","插件文件超过 2MB")
                        return String(b,Charsets.UTF_8)
                    }
                }
            }
            throw PluginException("E_INSTALL","插件跳转过多")
        }
    }
}
