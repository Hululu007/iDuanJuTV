package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/** P0/P1 低端盒子性能契约：设备分级、图片采样、输入防抖、动画降级、生命周期回收。 */
class TvLowMemoryPerformanceContractTest {
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/performance/DevicePerformanceProfile.kt")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val poster = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/AdaptivePosterImage.kt")
    private val design = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")
    private val motion = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/Motion.kt")
    private val prefetch = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvPrefetch.kt")
    private val activity = TvRepo.read("android/app/src/main/java/app/iduanju/MainActivity.kt")
    private val session = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")

    @Test fun deviceProfileUsesAllLowMemorySignals() {
        assertTrue(profile.contains("am.isLowRamDevice || total <= twoGb || am.memoryClass <= 192"))
        assertTrue(profile.contains("val androidApi: Int"))
        assertTrue(profile.contains("detailPrefetchConcurrency"))
    }

    @Test fun coilCacheAndPosterSamplingAreBounded() {
        assertTrue(app.contains("maxSizeBytes(perf.imageMemoryCacheMb * 1024 * 1024)"))
        assertTrue(app.contains("maxSizeBytes(perf.imageDiskCacheMb * 1024 * 1024)"))
        // 宽高双限（FIT 等比不裁主体）：超高竖图不再按宽解码出双倍高度位图（性能第一批-4）。
        assertTrue(poster.contains(".size(profile.posterWidthPx, profile.posterHeightPx)"))
        assertTrue(poster.contains("Bitmap.Config.RGB_565"))
        assertTrue(poster.contains(".crossfade(profile.animationsEnabled)"))
    }

    @Test fun lowEndDisablesPrefetchAndHeavyMotion() {
        assertTrue(prefetch.contains("detailPrefetchConcurrency == 0"))
        assertTrue(motion.contains("if (reduced) fadeIn(tween(QUICK))"))
        assertTrue(motion.contains("if (!app.iduanju.performance.DevicePerformanceProfile.currentOrHigh().animationsEnabled) return this"))
    }

    @Test fun confirmKeyIsDebouncedButDirectionKeysAreNotIntercepted() {
        // 确认键防抖改为「按下 / 释放」配对记账：长按重复直接吞掉，比时间窗在掉帧时更稳。
        assertTrue(design.contains("if (native.repeatCount > 0) return@onKeyEvent true"))
        assertTrue(design.contains("TvKeyPressGuard()"))
        val body = TvRepo.methodBody(design, "fun Modifier.tvRemoteClick")
        assertTrue(!body.contains("KEYCODE_DPAD_LEFT"))
        assertTrue(!body.contains("KEYCODE_DPAD_RIGHT"))
    }

    @Test fun backgroundAndTrimMemoryReleaseHeavyResources() {
        assertTrue(activity.contains("PlayerSession.pauseForBackground()"))
        // TV 端没有画中画：退后台一律暂停，不再保留 PiP 分支。
        assertTrue(!activity.contains("PipHost"))
        assertTrue(!activity.contains("onPictureInPictureModeChanged"))
        assertTrue(session.contains("player.stop()"))
        assertTrue(app.contains("override fun onTrimMemory(level: Int)"))
        assertTrue(app.contains("imageLoader(this).memoryCache?.clear()"))
        assertTrue(app.contains("PlayerSession.onMemoryPressure(level)"))
    }
}
