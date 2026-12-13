package app.iduanju.ui.home

import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGSeries
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * 首页榜单的磁盘快照：**先用后刷**。
 *
 * 冷启动时先读上一次成功加载的首屏内容，立即有画面；网络请求仍会照常发起，
 * 回来后覆盖内存并重写快照。这样「载入速度」不再取决于第一屏的网络往返。
 *
 * 约束：
 * - 只缓存首页/榜单列表（HGSeries），不缓存播放地址、不缓存进度；
 * - 只写 app 私有目录（filesDir/board-snapshot.json）；
 * - 读取失败、格式变化、版本升级一律当作没有快照，不影响原有网络加载。
 */
internal object BoardSnapshot {
    private const val FILE = "board-snapshot.json"
    private const val MAX_ITEMS_PER_BOARD = 60

    private val gson = Gson()
    private val type = object : TypeToken<Map<String, List<HGSeries>>>() {}.type
    @Volatile private var loaded = false

    private fun file(): File = File(IdjApp.instance.filesDir, FILE)

    /** 读一次磁盘快照；只在首次调用时真正读盘，之后是空操作。可在任意线程调用。 */
    @Synchronized
    fun readOnce(): Map<String, List<HGSeries>> {
        if (loaded) return emptyMap()
        loaded = true
        return runCatching {
            val f = file()
            if (!f.isFile || f.length() <= 0L) return emptyMap()
            val map: Map<String, List<HGSeries>>? = gson.fromJson(f.readText(), type)
            map.orEmpty()
        }.onFailure { android.util.Log.w("IDJ", "board snapshot read failed: ${it.javaClass.simpleName}") }
            .getOrDefault(emptyMap())
    }

    /** 把所有内存中的榜单写回磁盘（后台线程调用；写失败只记日志）。 */
    fun write(items: Map<String, List<HGSeries>>) {
        runCatching {
            val map = items.mapValues { (_, list) -> list.take(MAX_ITEMS_PER_BOARD) }
            val tmp = File(IdjApp.instance.filesDir, "$FILE.tmp")
            tmp.writeText(gson.toJson(map, type))
            // 原子替换，避免写一半被读成坏快照。
            if (!tmp.renameTo(file())) { file().writeText(tmp.readText()); tmp.delete() }
        }.onFailure { android.util.Log.w("IDJ", "board snapshot write failed: ${it.javaClass.simpleName}") }
    }
}
