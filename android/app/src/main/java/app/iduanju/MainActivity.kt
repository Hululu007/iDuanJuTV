package app.iduanju

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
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
        // TV 硬规定：启动窗口立刻显示品牌底图，进程/首帧就绪前不再是一块纯黑（手机/平板不改）。
        if (tv) window.setBackgroundDrawableResource(R.drawable.tv_start)
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalTvMode provides tv,
                LocalDensity provides Density(base.density, base.fontScale * if (tv) TV_FONT_SCALE else 1f),
            ) {
                IdjTheme {
                    Surface(Modifier.fillMaxSize(), color = IdjThemeColors.bg) {
                        val app = application as IdjApp
                        // TV：载入页→首页的淡入缩短到 120ms，减少「已经好了还在淡」的感知等待；
                        // 手机/平板保持原 300ms。
                        Crossfade(
                            app.tvStartupState,
                            animationSpec = androidx.compose.animation.core.tween(if (tv) 120 else 300),
                            label = "tvStartup",
                        ) { state ->
                            if (!tv || state == IdjApp.TvStartupState.Ready) {
                                RootScreen(initialRoute = intent?.getStringExtra("route"))
                            } else {
                                TvStartupScreen(state, app.tvStartupMessage) { app.retryTvInitialization() }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PipHost.onUserLeaveHint?.invoke()
    }

    override fun onPause() {
        // 普通失去前台时先暂停；画中画仍继续播放。
        if (!PipHost.isInPip.value && !isInPictureInPictureMode) {
            app.iduanju.ui.player.PlayerSession.pauseForBackground()
        }
        super.onPause()
    }

    // 与手机版一致：切到后台补一次 WebDAV 自动同步（未开启/90 秒内已同步会直接返回）。
    override fun onStop() {
        if (!PipHost.isInPip.value && !isInPictureInPictureMode) {
            app.iduanju.ui.player.PlayerSession.pauseForBackground()
        }
        super.onStop()
        (application as? IdjApp)?.syncWebDavOnBackground()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipHost.isInPip.value = isInPictureInPictureMode
    }
}


@Composable
private fun TvStartupScreen(state: IdjApp.TvStartupState, message: String?, onRetry: () -> Unit) {
    val canRetry = state == IdjApp.TvStartupState.Timeout || state == IdjApp.TvStartupState.Failed
    BackHandler(enabled = canRetry, onBack = onRetry)
    Box(Modifier.fillMaxSize().background(Color(0xFF111317)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            // 与系统启动窗口同一张图，进程内首帧接上时不会出现「品牌图 → 纯文字」的跳变。
            Image(
                // 必须是位图：@mipmap/ic_launcher 在 API 26+ 是 <adaptive-icon> XML，
                // Compose 的 painterResource 只支持位图与 <vector>，加载它会在启动页抛异常。
                painterResource(R.drawable.launch_logo), null,
                Modifier.size(96.dp), contentScale = ContentScale.Fit,
            )
            Text("i短剧", color = Color.White, fontSize = 28.sp)
            Text(
                when (state) {
                    IdjApp.TvStartupState.Loading -> "正在载入..."
                    IdjApp.TvStartupState.Timeout -> "加载较慢，仍在继续；也可按返回重试"
                    IdjApp.TvStartupState.Failed -> message ?: "加载失败，可按返回重试"
                    IdjApp.TvStartupState.Ready -> ""
                },
                color = Color.White.copy(alpha = 0.78f), fontSize = 18.sp,
            )
            if (canRetry) Button(onClick = onRetry) { Text("重新加载") }
        }
    }
}
