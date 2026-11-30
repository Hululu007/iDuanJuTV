package app.iduanju

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.iduanju.ui.RootScreen
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.TV_FONT_SCALE
import app.iduanju.ui.components.isTelevision
import app.iduanju.ui.theme.IdjTheme
import app.iduanju.ui.theme.IdjThemeColors

object PipHost {
    val isInPip = mutableStateOf(false)
    var onUserLeaveHint: (() -> Unit)? = null
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if(BuildConfig.DEBUG) {
            app.iduanju.ui.UiEvidence.keepChrome=intent?.getBooleanExtra("qaKeepChrome",false) ?: false
            app.iduanju.ui.UiEvidence.page=intent?.getStringExtra("qaPage").orEmpty()
            app.iduanju.ui.UiEvidence.panel=intent?.getStringExtra("qaPanel")
            app.iduanju.ui.UiEvidence.scroll=intent?.getBooleanExtra("qaScroll",false) ?: false
            app.iduanju.ui.UiEvidence.landscape=intent?.getBooleanExtra("qaLandscape",false) ?: false
            app.iduanju.ui.UiEvidence.switchEpisode=intent?.getBooleanExtra("qaSwitch",false) ?: false
        }
        // 同一个 APK 兼容手机 + TV：电视上把 uiMode/LEANBACK 判定结果放进 LocalTvMode，
        // 并整体放大一点字号（10-foot UI，sp 放大、dp 间距不变）。
        val tv = isTelevision(this)
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalTvMode provides tv,
                LocalDensity provides Density(base.density, base.fontScale * if (tv) TV_FONT_SCALE else 1f),
            ) {
                IdjTheme {
                    Surface(Modifier.fillMaxSize(), color = IdjThemeColors.bg) {
                        RootScreen(initialRoute = intent?.getStringExtra("route"))
                    }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PipHost.onUserLeaveHint?.invoke()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipHost.isInPip.value = isInPictureInPictureMode
    }
}
