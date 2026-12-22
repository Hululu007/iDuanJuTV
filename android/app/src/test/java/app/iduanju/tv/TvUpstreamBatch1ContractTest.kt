package app.iduanju.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 上游第一批吸收契约：长视频预缓冲+错线程修复、无黑屏连播、封面失败占位。 */
class TvUpstreamBatch1ContractTest {
    private val session = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerSession.kt")
    private val driver = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/LongVideoPrefetchDriver.kt")
    private val media = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerMedia.kt")
    private val poster = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/AdaptivePosterImage.kt")

    @Test fun longVideoPrefetchReadsPositionOnMainThread() {
        // 错线程闪退修复（上游 0306dec）：ExoPlayer 位置只能在主线程读。
        assertTrue(driver.contains("withContext(Dispatchers.Main)"))
        assertTrue(driver.contains("player.currentPosition"))
        assertTrue(session.contains("startLongVideoPrefetch(p)"))
        assertTrue(session.contains("longVideoPrefetch?.stop()"))
        // 低端盒子不预缓冲，短剧不预缓冲。
        assertTrue(session.contains("DevicePerformanceProfile.current(ctx).lowEnd"))
        assertTrue(session.contains("it.type == \"shortdrama\""))
        // 独立缓存池，播放器读同一池。
        assertTrue(media.contains("object LongVideoCache"))
        assertTrue(media.contains("if (longVideo) LongVideoCache.get()"))
    }

    @Test fun autoNextIsSeamlessAndStartsFromZero() {
        // TV 从未引入播放列表队列（上游重复画面病根），不得引入。
        assertFalse(session.contains("addMediaSource"))
        assertFalse(session.contains("onMediaItemTransition"))
        assertTrue(session.contains("moveTo(epIndex + 1, positionMs = 0L, seamlessAuto = true)"))
        assertTrue(session.contains("if (switching && !seamlessAuto) shade = true"))
        assertTrue(session.contains("EpisodeCache.peek(nextEp.vid) != null"))
    }

    @Test fun posterFailureHasPlaceholderIcon() {
        assertTrue(poster.contains("Icons.Outlined.Movie"))
        assertTrue(poster.contains("IdjThemeColors.secondary.copy(alpha = 0.45f)"))
    }
}
