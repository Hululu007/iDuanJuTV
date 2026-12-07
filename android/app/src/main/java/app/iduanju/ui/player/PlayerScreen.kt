package app.iduanju.ui.player

import android.app.Activity
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.IdjApp
import app.iduanju.PipHost
import app.iduanju.ui.UiEvidence
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.theme.IdjTheme
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay

/**
 * The player of the app: short drama, long video, TVBox VOD, TVBox live.
 *
 * [startEp] is the episode number (`HGEpisode.ep`), the channel number of live lists. Playback itself lives in
 * [PlayerSession], which survives recompositions and rotation; this composable only lays out surface, gestures, chrome
 * and panels and never reads the clock, so playback ticks do not recompose it.
 */
@Composable
fun PlayerScreen(seriesId: String, startEp: Int, onBack: () -> Unit, queue: VideoQueueSession? = null, onSwitchSeries: (String) -> Unit = {}) {
    // The player is dark in both themes.
    IdjTheme(dark = true) { PlayerContent(seriesId, startEp, onBack, queue, onSwitchSeries) }
}

@Composable
private fun PlayerContent(seriesId: String, startEp: Int, onBack: () -> Unit, queue: VideoQueueSession?, onSwitchSeries: (String) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val metrics = LocalLayoutMetrics.current
    val dims = remember(metrics) { PlayerDimens(metrics) }
    val scope = rememberCoroutineScope()
    val session = remember(seriesId, queue?.player) { PlayerSession(ctx.applicationContext, seriesId, startEp, queue, scope) }
    val ui = remember(seriesId) { PlayerUi(ctx.applicationContext) }
    val enhance = remember(session) { EnhanceState(ctx.applicationContext, session) }
    val nextDrama = remember(session) { NextDramaController(ctx.applicationContext, session) }
    val seekPreview = remember { SeekPreviewState() }
    val switchSeries by rememberUpdatedState(onSwitchSeries)
    // TV 直播 OK 三段式：长按收藏当前频道，短按打开频道列表；关闭面板后由 KeyUp 恢复正常遥控链。
    ui.tvOkFavorite = {
        if (session.channelList && session.episode != null) {
            val idj = IdjApp.instance.tvbox
            idj.toggleFavorite(session.episode!!.title)
            session.hint = if (idj.isFavorite(session.episode!!.title)) "已收藏频道" else "已取消收藏"
        }
    }
    ui.tvOkOpenChannels = {
        ui.panel = null
        ui.channelDrawer = false
        ui.showChrome = true
        ui.panel = PlayerPanel.Channels
    }
    DisposableEffect(session) {
        session.beforePrepare = { enhance.sync(activity); enhance.install() }
        session.onEffectFailure = { enhance.onFailure() }
        session.onFinalEnded = { nextDrama.onFinalEnded() }
        session.hasSurface = { enhance.textureView?.isAvailable == true }
        session.isTvPlayback = ui.tvMode
        session.fillVideo = ui.fill
        nextDrama.onSwitchSeries = { switchSeries(it) }
        session.start()
        onDispose { session.release() }
    }
    LaunchedEffect(ui.fill, ui.tvMode) {
        session.isTvPlayback = ui.tvMode
        session.fillVideo = ui.fill
    }
    LaunchedEffect(queue?.index, queue?.loading, queue?.failure, queue?.detail) { queue?.let(session::onQueue) }
    LaunchedEffect(session.fixture) {
        if (!session.fixture) return@LaunchedEffect
        if (UiEvidence.switchEpisode) { delay(6_000); session.next() }
    }

    val label = rememberEpisodeLabel(session, startEp)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session, activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                val pipNow = PipHost.isInPip.value || (activity?.isInPictureInPictureMode == true)
                if (!pipNow && !session.queued && session.player.isPlaying) {
                    session.player.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    PlayerWindowEffects(session, ui, enhance, activity, ctx, dims.landscape)
    PlayerMediaSessionEffects(session, ctx, label)
    nextDrama.Effects(paused = ui.panel != null)

    // First-frame handoff never outlives two seconds.
    LaunchedEffect(session.handoff) { if (session.handoff != null) { delay(2_000); session.handoff = null } }
    val scrubbing by remember { derivedStateOf { seekPreview.active } }
    // TV（WebHTV 行为）：控制栏由用户呼出 / 返回键关闭，不自动收起；自动隐藏只属于手机 / 平板。
    val isTv = LocalTvMode.current
    val tvChromeHeld = isTv || ui.panel != null || scrubbing || ui.channelDrawer || !session.playing
    LaunchedEffect(ui.showChrome, tvChromeHeld, session.playing) {
        if (ui.showChrome && !tvChromeHeld) { delay(4_000); if (!tvChromeHeld) ui.showChrome = false }
    }
    // Leaving landscape closes the drawer; the panel takes over in portrait.
    LaunchedEffect(dims.landscape) { if (!dims.landscape) ui.channelDrawer = false }

    // Pad 双栏选集只属于大屏平板；TV 不进入这条路径。
    val rootFocus = remember { FocusRequester() }
    val menuControlFocus = remember { FocusRequester() }
    // TV：MENU 键再次呼出控制栏时，不重复请求首焦点，避免用户正在操作菜单时被拉回第一项。
    var menuPulseSeen by remember { mutableStateOf(0) }
    LaunchedEffect(isTv) {
        if (isTv) {
            delay(120)
            runCatching { rootFocus.requestFocus() }
        }
    }
    LaunchedEffect(isTv, ui.showChrome, ui.panel, ui.channelDrawer) {
        if (isTv && !ui.showChrome && ui.panel == null && !ui.channelDrawer) runCatching { rootFocus.requestFocus() }
    }
    // 直播按菜单键呼出控制栏：焦点若在刚关闭的面板里会被带走，这里钉回根节点，方向键即可走进控制条。
    LaunchedEffect(ui.tvMenuPulse) {
        if (isTv && ui.tvMenuPulse > menuPulseSeen) {
            delay(120)
            ui.showChrome = true
            runCatching { menuControlFocus.requestFocus() }
            menuPulseSeen = ui.tvMenuPulse
        }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            // 电视遥控按键（onKeyEvent 在焦点链末端，不抢控制栏内部按钮的焦点导航）。
            .onKeyEvent { e -> if (isTv) onTvRemoteKey(e, session, ui, onBack) else false }
            .then(if (isTv) Modifier.focusRequester(rootFocus).focusable() else Modifier)
    ) {
        PlayerStage(session, ui, enhance, nextDrama, seekPreview, dims, label, onBack, onSwitchSeries, menuControlFocus, {
            val text = if (session.channelList) session.episode?.title.orEmpty() else session.detail?.title.orEmpty()
            if (text.isNotEmpty()) {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("title", text))
                session.hint = if (session.channelList) "已复制频道名" else "已复制剧名"
            }
        }, Modifier.fillMaxSize())
    }
}

/**
 * 电视遥控按键（手机端不启用）：
 * 控制栏显示时方向键 / OK 交给控件焦点导航；控制栏隐藏时左 / 右 = ±10 s（直播换台）、上 / 下调出控制栏。
 * 菜单键 = 呼出控制栏并进入首个控件；播放键 = 播放暂停。
 * 媒体下一首 / 上一首 = 切集。返回值 true 表示按键已消费。
 */
private val TV_DPAD_KEYS = setOf(
    AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
    AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN,
    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, AndroidKeyEvent.KEYCODE_BUTTON_A,
)
private val TV_OK_KEYS = setOf(
    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, AndroidKeyEvent.KEYCODE_BUTTON_A,
)


private fun onTvRemoteKey(e: KeyEvent, session: PlayerSession, ui: PlayerUi, onBack: () -> Unit = {}): Boolean {
    val nativeCode = (e.nativeKeyEvent as AndroidKeyEvent).keyCode
    val androidEvent = e.nativeKeyEvent as AndroidKeyEvent
    if (e.type != KeyEventType.KeyDown) {
        if (e.type == KeyEventType.KeyUp && nativeCode in TV_OK_KEYS) {
            // KeyUp 收尾：长按已经完成动作时直接复位；短按在这里才打开频道列表，避免数字遥控器把短按误判成长按。
            if (session.live && !ui.showChrome && ui.panel == null && !ui.channelDrawer) {
                if (ui.tvOkLongFired) {
                    ui.tvOkArmed = false
                    ui.tvOkLongFired = false
                    return true
                }
                if (ui.tvOkArmed) {
                    ui.tvOkArmed = false
                    ui.tvOkOpenChannels?.invoke()
                    return true
                }
            }
            ui.tvOkArmed = false
            ui.tvOkLongFired = false
            return false
        }
        return false
    }
    // 直播且无控制栏/面板/抽屉时拦截 OK KeyDown：repeatCount==0 先武装短按，repeat 进入长按收藏。
    if (session.live && !ui.showChrome && ui.panel == null && !ui.channelDrawer && nativeCode in TV_OK_KEYS) {
        if (androidEvent.repeatCount == 0 && !ui.tvOkArmed) {
            ui.tvOkArmed = true
            ui.tvOkLongFired = false
            return true
        }
        if (ui.tvOkArmed && !ui.tvOkLongFired && androidEvent.repeatCount > 0) {
            ui.tvOkLongFired = true
            ui.tvOkFavorite?.invoke()
            return true
        }
        if (ui.tvOkArmed) return true
    }
    // When a TV control/panel owns focus, let Compose deliver every D-pad/OK event to that focused target.
    // The root fallback handles only keys while chrome is hidden or when no panel/drawer is active.
    val tvChildOwnsFocus = ui.showChrome || ui.panel != null || ui.channelDrawer
    // Live playback owns directional keys while the live control row is closed; open panels retain D-pad focus navigation.
    if (tvChildOwnsFocus && nativeCode in TV_DPAD_KEYS && (!session.live || ui.panel != null || ui.channelDrawer)) return false
    if (session.live) {
        when (nativeCode) {
            AndroidKeyEvent.KEYCODE_DPAD_UP -> { if (session.hasPrev) session.prev(); return true }
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { if (session.hasNext) session.next(); return true }
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { session.switchSource(-1); return true }
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { session.switchSource(1); return true }
        }
    }
    when (nativeCode) {
        AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
            if (session.live) { session.switchSource(-1) } else session.seekBy(-10_000L)
            ui.showChrome = true
            return true
        }
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT, AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            if (session.live) { session.switchSource(1) } else session.seekBy(10_000L)
            ui.showChrome = true
            return true
        }
        // TV live uses up/down for channels; VOD keeps up/down to reveal the hidden control bar.
        AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
            if (!ui.showChrome) { ui.showChrome = true; return true }
            return false
        }
        AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, AndroidKeyEvent.KEYCODE_BUTTON_A -> {
            when {
                ui.panel != null -> return false // 面板内部自己处理焦点与选中
                ui.channelDrawer -> { ui.channelDrawer = false; return true }
                session.centerSuppressed -> { session.centerSuppressed = false; ui.showChrome = true; return true }
                // 对齐 FongMi：控制栏隐藏时 OK 只负责呼出控制栏并落焦首个控制项；
                // 控制栏已显示时把 OK 交给当前聚焦的控件（播放/暂停在中央大按钮上）。
                !ui.showChrome -> { ui.showChrome = true; ui.tvMenuPulse++; return true }
                else -> return false
            }
        }
        AndroidKeyEvent.KEYCODE_MENU -> {
            // 对齐 FongMi onMenu → showControl：所有播放模式统一呼出控制栏并落焦到首个控制项。
            ui.panel = null
            ui.channelDrawer = false
            ui.showChrome = true
            ui.tvMenuPulse++
            return true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY, AndroidKeyEvent.KEYCODE_MEDIA_PAUSE, AndroidKeyEvent.KEYCODE_HEADSETHOOK -> {
            session.togglePlay()
            ui.showChrome = true
            return true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> {
            if (!session.live) session.next()
            return true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
            if (!session.live) session.prev()
            return true
        }
        AndroidKeyEvent.KEYCODE_BACK -> {
            // WebHTV：控制栏或面板显示时，返回键先收界面；隐藏时才退出播放。
            when {
                ui.panel != null -> { ui.panel = null; return true }
                ui.channelDrawer -> { ui.channelDrawer = false; return true }
                ui.showChrome -> { ui.showChrome = false; ui.panel = null; return true }
                else -> { onBack(); return true }
            }
        }
        else -> return false
    }
}

@Composable
private fun PlayerStage(
    session: PlayerSession, ui: PlayerUi, enhance: EnhanceState, nextDrama: NextDramaController, seekPreview: SeekPreviewState, dims: PlayerDimens,
    label: String, onBack: () -> Unit, onSwitchSeries: (String) -> Unit,
    menuControlFocus: FocusRequester, onCopyTitle: () -> Unit, modifier: Modifier,
) {
    BoxWithConstraints(modifier.background(Color.Black).clipToBounds()) {
        val isTv = LocalTvMode.current
        val aspect = if (constraints.maxHeight > 0) constraints.maxWidth.toFloat() / constraints.maxHeight else 0.5625f
        val controls = ui.showChrome || ui.panel != null || ui.channelDrawer || session.error != null || nextDrama.countdownOn
        // One backdrop layer for every glass surface over the video; recorded only while one of them shows.
        val layer = rememberLayerBackdrop { drawRect(Color.Black); drawContent() }
        val backdrop: Backdrop? = if (controls && !isTv) layer else null
        Box(Modifier.fillMaxSize().then(if (controls && !isTv) Modifier.layerBackdrop(layer) else Modifier)) {
            PlayerSurface(session, ui, enhance, aspect, Modifier.fillMaxSize())
            DanmakuLayer(session, ui, dims)
        }
        PlayerStatus(session, backdrop)

        val chromeOn = ui.showChrome
        val fade = animateFloatAsState(if (ui.showChrome || ui.panel != null) 1f else 0f, DS.panel(), label = "chrome")
        val alpha = { fade.value }
        // Composed only while visible or fading, so a hidden HUD costs nothing.
        val present by remember { derivedStateOf { fade.value > 0.005f } }
        if (present) {
            val danmakuOpen by rememberUpdatedState(ui.panel == PlayerPanel.Danmaku)
            ChromeScrims({ fade.value }, { if (danmakuOpen) 0f else fade.value }, dims)
            // TV：FongMi 顶栏（返回 · 标题 · 分辨率），手机/平板残留顶栏已移除。
            TvTopBar(session, dims, label, chromeOn, alpha, onBack)
            if (ui.panel != PlayerPanel.Danmaku) BottomConsole(
                session, ui, dims, label, chromeOn, seekPreview, backdrop, alpha,
                canToggleOrientation = false, onOrientation = {},
                modifier = Modifier.align(Alignment.BottomCenter),
                tvMenuFocus = if (isTv) menuControlFocus else null,
            )
            // TV 播放操作统一收敛到底部 WebHTV 风格控制区，避免手机式侧栏形成第二套焦点域。
        }
        val ready = session.status.isEmpty() && session.error == null && session.firstFrame
        // TV：中央手机式 ±10s 圆形按钮组不渲染；遥控用左右键快进快退、底部菜单播放暂停。
        // Minimal 2 dp bottom edge progress while the HUD is hidden (no top title blocking portrait short dramas).
        if (!ui.showChrome && ui.panel == null && !session.live) EdgeProgressBar(session.clock, Modifier.align(Alignment.BottomCenter))
        // Floating seek-bar thumbnail above the thumb while scrubbing; draw-only, no touches.
        if (!session.live) SeekPreviewOverlay(state = seekPreview, extractor = session.seekExtractor, durationProvider = { session.clock.dur },
            coverUrl = session.detail?.cover.orEmpty(), portraitVideo = isPortraitMedia(session))
        nextDrama.CountdownCard(true, ui.panel != null, backdrop, Modifier.align(Alignment.Center).padding(horizontal = 24.dp))
        PanelHost(session, ui, enhance, nextDrama, dims, backdrop, onSwitchSeries, onCopyTitle)
    }
}

/** Comments: lanes under the top bar / cutout, never into the bottom controls. */
@Composable
private fun DanmakuLayer(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens) {
    val preview = ui.panel == PlayerPanel.Danmaku
    val ep = session.episode
    val rawTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    var top by remember { mutableStateOf(0.dp) }
    if (rawTop > top) top = rawTop
    if (session.channelList || !(preview || (ui.danmaku && ep != null && session.danmakuCapable))) return
    DanmakuOverlay(
        player = session.player,
        seriesId = session.seriesId,
        vid = ep?.vid.orEmpty(),
        laneTop = if (dims.landscape) 16.dp else top + (if (dims.tablet) 60.dp else 48.dp),
        bottomLimit = if (dims.landscape) 96.dp else 210.dp,
        previewActive = preview,
        externalUrl = session.danmakuUrl,
        externalLan = session.stream?.lan ?: true,
        playing = session.playing,
    ) { android.util.Log.i("IDJ", "danmaku: $it") }
}
