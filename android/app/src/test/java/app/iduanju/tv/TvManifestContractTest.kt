package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Manifest 契约（对应 WebHTV 的 leanback flavor 约定，本工程用单 APK + uses-feature required=false 达成同一效果）：
 * - 电视桌面有 LEANBACK_LAUNCHER 入口（banner 必备，缺了 TV 桌面会显示占位或编译失败）；
 * - leanback / touchscreen 都不 required——同一 APK 在手机商店和 TV 商店都可安装。
 */
class TvManifestContractTest {

    private val manifest = TvRepo.read("android/app/src/main/AndroidManifest.xml")

    @Test
    fun leanbackLauncherCategoryPresent() {
        assertTrue("TV 桌面必须有 LEANBACK_LAUNCHER 入口", manifest.contains("android.intent.category.LEANBACK_LAUNCHER"))
        // 兼容旧 TV 启动器必须保留 LAUNCHER；手机残留由 LEANBACK_LAUNCHER + TV-only 构建约束控制。
        assertTrue("兼容旧 TV 启动器必须保留 LAUNCHER", manifest.contains("android.intent.category.LAUNCHER"))
    }

    @Test
    fun leanbackFeatureNotRequired() {
        assertTrue(
            "leanback 必须 required=false",
            Regex("<uses-feature[^>]*android:name=\"android\\.software\\.leanback\"[^>]*android:required=\"false\"").containsMatchIn(manifest),
        )
    }

    @Test
    fun touchscreenFeatureNotRequired() {
        assertTrue("touchscreen 声明已移除", !manifest.contains("android.hardware.touchscreen"))
    }

    @Test
    fun bannerDeclaredAndPresent() {
        assertTrue("application 必须声明 android:banner（TV 桌面横幅）", manifest.contains("android:banner=\"@drawable/banner\""))
        assertTrue("banner.png 资源必须存在", TvRepo.exists("android/app/src/main/res/drawable-xhdpi/banner.png"))
    }
}
