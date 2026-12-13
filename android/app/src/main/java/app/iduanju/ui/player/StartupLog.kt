package app.iduanju.ui.player

import java.security.MessageDigest

/**
 * 起播分段计时（只观测，不参与任何播放决策）。
 *
 * 一次加载尝试在首帧（或失败）时输出**一行** `IDJ-PERF startup ...`，字段全部是耗时/计数/固定枚举：
 * `cache` 表示这次起播是否命中本地（hot=内存/磁盘已解析，prepared=预载就绪，cold=冷启动）。
 *
 * 不记录地址、header、cookie、token：episode 只保留 vid 的 MD5 前 8 位。
 * 目的：把「启动/起播慢」定位到具体阶段（取流 / 选流 / 打开 / 探测 / 首帧），
 * 避免凭感觉改参数。
 */
internal object StartupLog {
    const val TAG = "IDJ-PERF"

    /** 单调时钟，避免系统时间被校准后出现负耗时。 */
    fun now(): Long = System.nanoTime() / 1_000_000L

    fun epHash(vid: String): String =
        runCatching {
            MessageDigest.getInstance("MD5").digest(vid.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }.take(8)
        }.getOrDefault("--------")

    /** 一次加载尝试。字段从 IO 线程写入，主线程读取，全部 volatile。 */
    class Trace(val epHash: String, val live: Boolean, val t0: Long = now()) {
        /** hot | prepared | cold */
        @Volatile var cache: String = "cold"
        @Volatile var resolveMs: Long? = null
        @Volatile var pickMs: Long? = null
        @Volatile var openMs: Long? = null
        @Volatile var prepareMs: Long? = null
        @Volatile var firstFrameMs: Long? = null
        /** 首帧时的前向缓冲（ms）。 */
        @Volatile var bufferedMs: Long? = null
        @Volatile var stream: String? = null
        @Volatile var err: String? = null

        fun markResolve(from: Long) { resolveMs = now() - from }
        fun markPick(from: Long) { pickMs = now() - from }
        fun markOpen(from: Long) { openMs = now() - from }
        fun markPrepare(from: Long) { prepareMs = now() - from }

        fun emitFailure() {
            if (firstFrameMs != null) return
            android.util.Log.i(
                TAG,
                buildString {
                    append("startup fail ep=").append(epHash)
                    append(" live=").append(if (live) 1 else 0)
                    append(" cache=").append(cache)
                    append(" totalMs=").append(now() - t0)
                    append(" resolveMs=").append(resolveMs ?: -1)
                    append(" pickMs=").append(pickMs ?: -1)
                    append(" openMs=").append(openMs ?: -1)
                    append(" prepareMs=").append(prepareMs ?: -1)
                    stream?.let { append(" stream=").append(it) }
                    err?.let { append(" err=").append(it) }
                },
            )
        }

        fun emitFirstFrame(bufferedMs: Long?) {
            if (firstFrameMs != null) return
            firstFrameMs = now() - t0
            this.bufferedMs = bufferedMs
            android.util.Log.i(
                TAG,
                buildString {
                    append("startup ep=").append(epHash)
                    append(" live=").append(if (live) 1 else 0)
                    append(" cache=").append(cache)
                    append(" totalMs=").append(firstFrameMs)
                    append(" resolveMs=").append(resolveMs ?: -1)
                    append(" pickMs=").append(pickMs ?: -1)
                    append(" openMs=").append(openMs ?: -1)
                    append(" prepareMs=").append(prepareMs ?: -1)
                    append(" bufferedMs=").append(bufferedMs ?: -1)
                    stream?.let { append(" stream=").append(it) }
                },
            )
        }
    }
}
