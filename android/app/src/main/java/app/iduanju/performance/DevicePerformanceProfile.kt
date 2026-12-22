package app.iduanju.performance

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * 设备性能分级的单一事实源。只改变“本次运行的有效策略”，不会覆盖用户设置。
 * 廉价盒子固件的物理内存上报偶尔不准，因此 totalMem / memoryClass / isLowRamDevice 任一命中即降级。
 */
object DevicePerformanceProfile {
    enum class Tier { LOW, MEDIUM, HIGH }

    data class Snapshot(
        val tier: Tier,
        val androidApi: Int,
        val totalRamBytes: Long,
        val memoryClassMb: Int,
        val lowRamDevice: Boolean,
    ) {
        val lowEnd: Boolean get() = tier == Tier.LOW
        val animationsEnabled: Boolean get() = !lowEnd
        /** LOW 盒子不主动加载 FFmpeg / codec 列表；首次播放时由 Media3 按需初始化。 */
        val playerWarmupEnabled: Boolean get() = !lowEnd
        val detailPrefetchConcurrency: Int get() = when (tier) { Tier.LOW -> 0; Tier.MEDIUM -> 1; Tier.HIGH -> 2 }
        /** 下一集网络预热字节数；LOW 只解析地址，不与当前播放争带宽。 */
        val episodeWarmBytes: Long get() = when (tier) { Tier.LOW -> 0L; Tier.MEDIUM -> 512L * 1024; Tier.HIGH -> 1_500_000L }
        /** 首帧 Bitmap 按真实字节计费，LOW 完全关闭，避免额外占用约 20 MiB。 */
        val firstFrameCacheBytes: Int get() = when (tier) { Tier.LOW -> 0; Tier.MEDIUM -> 6 * 1024 * 1024; Tier.HIGH -> 16 * 1024 * 1024 }
        val detailCacheEntries: Int get() = when (tier) { Tier.LOW -> 8; Tier.MEDIUM -> 16; Tier.HIGH -> 32 }
        val posterWidthPx: Int get() = when (tier) { Tier.LOW -> 240; Tier.MEDIUM -> 360; Tier.HIGH -> 540 }
        val posterHeightPx: Int get() = posterWidthPx * 4 / 3
        /** 模糊背景小图解码宽度：背景只看色块，96–160px 足够；原 TV 按 posterWidthPx*2 解码（最高 1080 宽）。 */
        val blurredBackdropWidthPx: Int get() = when (tier) { Tier.LOW -> 96; Tier.MEDIUM -> 120; Tier.HIGH -> 160 }
        val imageMemoryCacheMb: Int get() = when (tier) { Tier.LOW -> 20; Tier.MEDIUM -> 56; Tier.HIGH -> 112 }
        val imageDiskCacheMb: Long get() = when (tier) { Tier.LOW -> 64; Tier.MEDIUM -> 128; Tier.HIGH -> 256 }
    }

    @Volatile
    private var value: Snapshot? = null

    fun initialize(context: Context): Snapshot {
        value?.let { return it }
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val total = info.totalMem
        val twoGb = 2L * 1024 * 1024 * 1024
        val fourGb = 4L * 1024 * 1024 * 1024
        val tier = when {
            am.isLowRamDevice || total <= twoGb || am.memoryClass <= 192 -> Tier.LOW
            total <= fourGb || am.memoryClass <= 384 -> Tier.MEDIUM
            else -> Tier.HIGH
        }
        return Snapshot(tier, Build.VERSION.SDK_INT, total, am.memoryClass, am.isLowRamDevice).also { value = it }
    }

    fun current(context: Context): Snapshot = value ?: initialize(context.applicationContext)
    fun currentOrHigh(): Snapshot = value ?: Snapshot(Tier.HIGH, Build.VERSION.SDK_INT, 8L shl 30, 512, false)
}
