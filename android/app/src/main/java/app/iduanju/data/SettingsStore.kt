package app.iduanju.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.iduanju.ui.theme.IdjThemeStyle

/** Public hygiene: optional player device override "did,iid" — never hard-coded. */
class SettingsStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)

    fun playerDeviceOverride(): Pair<String, String>? {
        val s = sp.getString("hg.purePlayerDevice", null) ?: return null
        val p = s.split(",", limit = 2).map { it.trim() }
        return if (p.size == 2 && p[0].isNotEmpty() && p[1].isNotEmpty()) p[0] to p[1] else null
    }

    fun setPlayerDeviceOverride(did: String?, iid: String?) {
        if (did.isNullOrBlank() || iid.isNullOrBlank()) sp.edit().remove("hg.purePlayerDevice").apply()
        else sp.edit().putString("hg.purePlayerDevice", "$did,$iid").apply()
    }

    /** Developer option: let the player/media download follow the system proxy (default off = iOS parity). */
    var playerUsesSystemProxy: Boolean
        get() = sp.getBoolean("dev.playerSystemProxy", false)
        set(v) { sp.edit().putBoolean("dev.playerSystemProxy", v).apply(); app.iduanju.core.hongguo.HGNet.playerUsesSystemProxy = v }

    var adStripEnabled: Boolean
        get() = sp.getBoolean("stv.hls.adstrip", sp.getBoolean("adStrip", true))
        set(v) { sp.edit().putBoolean("stv.hls.adstrip", v).apply() }

    var prefetchEnabled: Boolean
        get() = sp.getBoolean("prefetchEnabled", true)
        set(v) { sp.edit().putBoolean("prefetchEnabled", v).apply() }

    var playbackCacheMB: Int
        get() = sp.getInt("playbackCacheMB", 600).coerceIn(100, 2000)
        set(v) { sp.edit().putInt("playbackCacheMB", v.coerceIn(100, 2000)).apply() }

    /** 长视频字节预算预缓冲（上游 U17，独立磁盘池 LongVideoCache 2 GB LRU）。 */
    var longVideoPrefetchMB: Int
        get() = app.iduanju.core.playback.PrefetchSettings.sanitize(sp.getInt(app.iduanju.core.playback.PrefetchSettings.KEY, app.iduanju.core.playback.PrefetchSettings.DEFAULT_MB))
        set(v) { sp.edit().putInt(app.iduanju.core.playback.PrefetchSettings.KEY, app.iduanju.core.playback.PrefetchSettings.sanitize(v)).apply() }

    /** 主题风格（炭灰橙光 / Liquid Glass），切换即时生效并持久化。 */
    var themeStyle: IdjThemeStyle by mutableStateOf(IdjThemeStyle.fromId(sp.getString("ui.themeStyle", null)))
        private set
    fun updateThemeStyle(style: IdjThemeStyle) {
        themeStyle = style
        sp.edit().putString("ui.themeStyle", style.id).apply()
    }

    var danmakuArea: Float
        get() = sp.getFloat("danmakuArea", 1f / 3f)
        set(v) { sp.edit().putFloat("danmakuArea", v).apply() }
}
