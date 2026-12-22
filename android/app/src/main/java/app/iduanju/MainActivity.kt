package app.iduanju

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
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
                // 主题：TV 恒深色（炭灰橙光 / Liquid Glass 设置切换），手机 / 平板跟随系统深浅。
                IdjTheme(dark = tv || isSystemInDarkTheme(), style = (application as IdjApp).settings.themeStyle) {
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

    override fun onPause() {
        // TV 端没有画中画，失去前台即暂停并要求播放器让出音频通道。
        app.iduanju.ui.player.PlayerSession.pauseForBackground()
        super.onPause()
    }

    // 与手机版一致：切到后台补一次 WebDAV 自动同步（未开启/90 秒内已同步会直接返回）。
    override fun onStop() {
        app.iduanju.ui.player.PlayerSession.pauseForBackground()
        super.onStop()
        (application as? IdjApp)?.syncWebDavOnBackground()
        // TV 上「按返回退出」走的是 finish()：此时 isFinishing 为真，音乐不能留在前台服务里继续播。
        // 配置变更（旋转 / 主题切换）不算退出，不在这里收播放会话。
        if (isFinishing && !isChangingConfigurations) stopMusicForExit()
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) stopMusicForExit()
        super.onDestroy()
    }

    /**
     * 退出 App 时收掉音乐播放：只有音乐对象已经被创建过（用户真正进过音乐页 / 播过歌）才构造它，
     * 避免为了「退出时清理」把 lazy 的音乐栈在没用的机器上创建出来。
     */
    private fun stopMusicForExit() {
        val app = application as? IdjApp ?: return
        if (!app.musicStackInitialized) return
        runCatching { app.musicPlayer.shutdown() }
    }
}


@Composable
private fun TvStartupScreen(state: IdjApp.TvStartupState, message: String?, onRetry: () -> Unit) {
    val canRetry = state == IdjApp.TvStartupState.Timeout || state == IdjApp.TvStartupState.Failed
    BackHandler(enabled = canRetry, onBack = onRetry)
    Box(Modifier.fillMaxSize().background(Color(0xFF141414)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            // 与系统启动窗口同一张图，进程内首帧接上时不会出现「品牌图 → 纯文字」的跳变。
            Image(
                // 必须是位图：@mipmap/ic_launcher 在 API 26+ 是 <adaptive-icon> XML，
                // Compose 的 painterResource 只支持位图与 <vector>，加载它会在启动页抛异常。
                painterResource(R.drawable.launch_logo), null,
                Modifier.size(96.dp), contentScale = ContentScale.Fit,
            )
            Text("i短剧", color = Color(0xFFF7F3EA), fontSize = 28.sp)
            Text(
                when (state) {
                    IdjApp.TvStartupState.Loading -> "正在载入..."
                    IdjApp.TvStartupState.Timeout -> "加载较慢，仍在继续；也可按返回重试"
                    IdjApp.TvStartupState.Failed -> message ?: "加载失败，可按返回重试"
                    IdjApp.TvStartupState.Ready -> ""
                },
                color = Color(0xFFF7F3EA).copy(alpha = 0.78f), fontSize = 18.sp,
            )
            if (canRetry) Button(onClick = onRetry) { Text("重新加载") }
        }
    }
}
