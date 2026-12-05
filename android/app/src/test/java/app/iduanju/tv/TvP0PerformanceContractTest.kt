package app.iduanju.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV P0：启动任务错峰、重服务惰性访问、图片/详情/首帧缓存有界及无入口代码减法。 */
class TvP0PerformanceContractTest {
    private val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
    private val profile = TvRepo.read("android/app/src/main/java/app/iduanju/performance/DevicePerformanceProfile.kt")
    private val catalog = TvRepo.read("android/app/src/main/java/app/iduanju/data/Catalog.kt")
    private val episodeCache = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/EpisodeCache.kt")
    private val profileScreen = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt")
    private val manifest = TvRepo.read("android/app/src/main/AndroidManifest.xml")
    private val gradle = TvRepo.read("android/app/build.gradle.kts")

    @Test fun startupHeavyWorkIsSerializedAndLowEndSkipsWarmup() {
        assertTrue(root.contains("TvStartupWorkCoordinator"))
        assertTrue(root.contains("awaitFirstContentReady"))
        assertTrue(root.contains("runAfterFirstContent"))
        assertFalse(root.contains("delay(1_500)"))
        assertFalse(root.contains("delay(2_000)"))
        assertTrue(profile.contains("playerWarmupEnabled"))
    }

    @Test fun profileNeverCreatesTvboxJustToRenderCount() {
        assertTrue(profileScreen.contains("tvboxOrNull?.repos?.size"))
        assertTrue(profileScreen.contains("TVBoxStore.peekRepoCount"))
        assertFalse(profileScreen.contains("ia.tvbox.repos.size"))
    }

    @Test fun allTvPosterListsUseBoundedRequests() {
        val paths = listOf(
            "android/app/src/main/java/app/iduanju/tvbox/TVBoxHubScreen.kt",
            "android/app/src/main/java/app/iduanju/ui/category/CategoryScreen.kt",
            "android/app/src/main/java/app/iduanju/ui/profile/ProfileScreen.kt",
        )
        paths.forEach { path ->
            val source = TvRepo.read(path)
            assertTrue("$path 应使用 AdaptivePosterImage", source.contains("AdaptivePosterImage("))
        }
    }

    @Test fun catalogAndFramesHaveByteBoundedCachesAndTrimHooks() {
        assertTrue(catalog.contains("BoundedLruCache"))
        assertTrue(catalog.contains("fun trimMemory("))
        assertFalse(catalog.contains("detailCache = java.util.concurrent.ConcurrentHashMap"))
        assertTrue(episodeCache.contains("allocationByteCount"))
        assertTrue(episodeCache.contains("fun trimMemory("))
        assertTrue(episodeCache.contains("firstFrameCacheBytes"))
    }

    @Test fun lowEndDisablesHeavyEpisodePreloadAndFrameExtraction() {
        assertTrue(profile.contains("episodeWarmBytes"))
        assertTrue(profile.contains("firstFrameCacheBytes"))
        assertTrue(episodeCache.contains("if (profile.episodeWarmBytes <= 0L) return"))
        assertTrue(episodeCache.contains("if (profile.firstFrameCacheBytes <= 0) return"))
        // 回归：LruCache(maxSize) 不允许 <= 0，低端档 0 字节必须 coerceAtLeast(1)，否则进播放器即闪退。
        assertTrue(episodeCache.contains("firstFrameCacheBytes.coerceAtLeast(1)"))
    }

    @Test fun deadBackupAndLicenseUiAndCameraScannerAreRemoved() {
        val rootDir = TvRepo.root.toFile()
        assertFalse(java.io.File(rootDir, "android/app/src/main/java/app/iduanju/data/BackupTransfer.kt").exists())
        assertFalse(java.io.File(rootDir, "android/app/src/main/java/app/iduanju/ui/profile/BackupTransferDialog.kt").exists())
        assertFalse(java.io.File(rootDir, "android/app/src/main/java/app/iduanju/ui/profile/LicensesScreen.kt").exists())
        assertFalse(gradle.contains("com.journeyapps:zxing-android-embedded"))
        assertFalse(manifest.contains("android.permission.CAMERA"))
        assertFalse(manifest.contains("android.hardware.camera"))
    }
}
