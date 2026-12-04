package app.iduanju.ui.player

import android.app.Activity
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import app.iduanju.BuildConfig
import app.iduanju.PipHost
import app.iduanju.ui.UiEvidence
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.MiniButton
import app.iduanju.ui.theme.IdjDarkColors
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
    val scope = rememberCoroutineScope()
    val metrics = LocalLayoutMetrics.current
    val dims = remember(metrics) { PlayerDimens(metrics) }
    val inPip by PipHost.isInPip

    val session = remember(seriesId, queue?.player) { PlayerSession(ctx.applicationContext, seriesId, startEp, queue, scope) }
    val ui = remember(seriesId) { PlayerUi(ctx.applicationContext) }
    val enhance = remember(session) { EnhanceState(ctx.applicationContext, session) }
    val nextDrama = remember(session) { NextDramaController(ctx.applicationContext, session) }
    val hud = remember { GestureHud() }
    val seekPreview = remember { SeekPreviewState() }
    val pip = remember(session, activity) { PlayerPip(ctx, activity, session, ui) }
    val switchSeries by rememberUpdatedState(onSwitchSeries)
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
        if (UiEvidence.landscape) setLandscape(activity, ui, true)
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
    pip.Effects(inPip)
    nextDrama.Effects(paused = ui.panel != null)

    // First-frame handoff never outlives two seconds.
    LaunchedEffect(session.handoff) { if (session.handoff != null) { delay(2_000); session.handoff = null } }
    val scrubbing by remember { derivedStateOf { seekPreview.active } }
    // TV（WebHTV 行为）：控制栏由用户呼出 / 返回键关闭，不自动收起；自动隐藏只属于手机 / 平板。
    val isTv = LocalTvMode.current
    val tvChromeHeld = isTv || ui.panel != null || scrubbing || ui.channelDrawer || !session.playing ||
        (BuildConfig.DEBUG && UiEvidence.keepChrome)
    LaunchedEffect(ui.showChrome, tvChromeHeld, session.playing) {
        if (ui.showChrome && !tvChromeHeld) { delay(4_000); if (!tvChromeHeld) ui.showChrome = false }
    }
    // Leaving landscape closes the drawer; the panel takes over in portrait.
    LaunchedEffect(dims.landscape) { if (!dims.landscape) ui.channelDrawer = false }

    val padCapable = !inPip && dims.tablet && dims.landscape && metrics.widthDp >= 840 && !session.channelList && isPortraitMedia(session) && session.detail != null
    val rootFocus = remember { FocusRequester() }
    val menuControlFocus = remember { FocusRequester() }
    // TV：MENU 键再次呼出控制栏时，不重复请求首焦点，避免用户正在操作菜单时被拉回第一项。
    var menuPulseSeen by remember { mutableStateOf(0) }
    LaunchedEffect(isTv) {
        if (isTv) {
            ui.locked = false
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
    Row(
        Modifier.fillMaxSize().background(Color.Black)
            // 电视遥控按键（onKeyEvent 在焦点链末端，不抢控制栏内部按钮的焦点导航）。
            .onKeyEvent { e -> if (isTv) onTvRemoteKey(e, session, ui, onBack) else false }
            .then(if (isTv) Modifier.focusRequester(rootFocus).focusable() else Modifier)
    ) {
        PlayerStage(session, ui, enhance, nextDrama, hud, seekPreview, dims, inPip, label, activity, padCapable, onBack, { pip.enter() }, onSwitchSeries, menuControlFocus, {
            val text = if (session.channelList) session.episode?.title.orEmpty() else session.detail?.title.orEmpty()
            if (text.isNotEmpty()) {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("title", text))
                session.hint = if (session.channelList) "已复制频道名" else "已复制剧名"
            }
        }, Modifier.weight(1f).fillMaxHeight())
        if (padCapable && ui.padDrawerOpen) PadDrawer(session, ui, onSwitchSeries)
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

private fun onTvRemoteKey(e: KeyEvent, session: PlayerSession, ui: PlayerUi, onBack: () -> Unit = {}): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    // 锁屏时只留给界面上的解锁按钮，避免遥控误触播放。
    val nativeCode = (e.nativeKeyEvent as AndroidKeyEvent).keyCode
    if (ui.locked) {
        // 菜单键也作为解锁快捷键；其余按键交给解锁按钮的焦点点击。
        if (nativeCode == AndroidKeyEvent.KEYCODE_MENU) {
            ui.locked = false
            ui.showChrome = true
            return true
        }
        return false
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
    session: PlayerSession, ui: PlayerUi, enhance: EnhanceState, nextDrama: NextDramaController, hud: GestureHud, seekPreview: SeekPreviewState, dims: PlayerDimens,
    inPip: Boolean, label: String, activity: Activity?, padCapable: Boolean, onBack: () -> Unit, onPip: () -> Unit, onSwitchSeries: (String) -> Unit,
    menuControlFocus: FocusRequester, onCopyTitle: () -> Unit, modifier: Modifier,
) {
    BoxWithConstraints(modifier.background(Color.Black).clipToBounds()) {
        val isTv = LocalTvMode.current
        val aspect = if (constraints.maxHeight > 0) constraints.maxWidth.toFloat() / constraints.maxHeight else 0.5625f
        val height = constraints.maxHeight.toFloat()
        val controls = !inPip && (ui.showChrome || ui.panel != null || ui.channelDrawer || session.error != null || nextDrama.countdownOn)
        // One backdrop layer for every glass surface over the video; recorded only while one of them shows.
        val layer = rememberLayerBackdrop { drawRect(Color.Black); drawContent() }
        val backdrop: Backdrop? = if (controls && !isTv) layer else null
        Box(Modifier.fillMaxSize().then(if (controls && !isTv) Modifier.layerBackdrop(layer) else Modifier)) {
            PlayerSurface(session, ui, enhance, aspect, height, nextDrama, Modifier.fillMaxSize())
            DanmakuLayer(session, ui, dims, inPip)
        }
        if (!isTv) GestureLayer(session, ui, hud, nextDrama, activity, inPip, Modifier.fillMaxSize())
        if (inPip) return@BoxWithConstraints

        PlayerStatus(session, backdrop)
        hud.Overlay(true, Modifier.align(Alignment.Center))

        val chromeOn = ui.showChrome && !ui.locked
        val fade = animateFloatAsState(if (ui.showChrome || ui.panel != null) 1f else 0f, DS.panel(), label = "chrome")
        val alpha = { fade.value }
        // Composed only while visible or fading, so a hidden HUD costs nothing.
        val present by remember { derivedStateOf { fade.value > 0.005f } }
        if (present) {
            val locked by rememberUpdatedState(ui.locked)
            val danmakuOpen by rememberUpdatedState(ui.panel == PlayerPanel.Danmaku)
            ChromeScrims({ if (locked) 0f else fade.value }, { if (locked || danmakuOpen) 0f else fade.value }, dims)
            if (!ui.locked) {
                // TV：FongMi 顶栏（返回 · 标题 · 分辨率），其余平台保持原顶栏。
                if (isTv) TvTopBar(session, dims, label, chromeOn, alpha, onBack)
                else TopBar(session, ui, enhance, dims, label, chromeOn, padCapable, alpha, onBack, onPip)
            }
            if (!ui.locked && ui.panel != PlayerPanel.Danmaku) BottomConsole(
                session, ui, dims, label, chromeOn, seekPreview, backdrop, alpha,
                // A tablet held in landscape has nothing to exit; only offer the toggle where it can act.
                // TV 没有横竖屏切换：不显示手机式全屏/旋转控件。
                canToggleOrientation = !isTv && !(dims.tablet && dims.landscape && ui.manualLandscape != true),
                onOrientation = { setLandscape(activity, ui, !dims.landscape) },
                modifier = Modifier.align(Alignment.BottomCenter),
                tvMenuFocus = if (isTv) menuControlFocus else null,
            )
            // TV 播放操作统一收敛到底部 WebHTV 风格控制区，避免手机式侧栏形成第二套焦点域。
        }
        // 锁屏后只保留一个可聚焦的解锁入口，避免遥控在隐藏控件里找不到焦点。
        val unlockFocus = remember { FocusRequester() }
        LaunchedEffect(isTv, ui.locked) {
            if (isTv && ui.locked) { delay(60); runCatching { unlockFocus.requestFocus() } }
        }
        if (isTv && ui.locked) TvLockedBadge(ui, unlockFocus, Modifier.align(Alignment.TopEnd))
        // Screen lock is a phone/tablet interaction; TV hides the lock control entirely.
        if (!LocalTvMode.current && (dims.wide || ui.locked) && ui.panel == null && present) Box(Modifier.align(Alignment.CenterStart).padding(start = dims.pad).graphicsLayer { this.alpha = fade.value }) {
            CircleBtn(if (ui.locked) Icons.Filled.Lock else Icons.Filled.LockOpen, if (ui.locked) "解锁" else "锁屏", ui.showChrome, dims.button, dims.buttonIcon,
                tint = if (ui.locked) IdjDarkColors.accent else Color.White) {
                ui.locked = !ui.locked
                ui.showChrome = true
                session.hint = if (ui.locked) "已锁定屏幕" else "已解锁"
            }
        }
        val ready = session.status.isEmpty() && session.error == null && session.firstFrame
        // TV：中央手机式 ±10s 圆形按钮组不渲染；遥控用左右键快进快退、底部菜单播放暂停。
        if (session.live) {
            CenterTransport(session, dims, ui.showChrome && (ready || isTv) && !session.centerSuppressed && !ui.locked && ui.panel == null && !ui.channelDrawer && !nextDrama.countdownOn,
                backdrop, Modifier.align(Alignment.Center))
        }
        // Minimal 2 dp bottom edge progress while the HUD is hidden (no top title blocking portrait short dramas).
        if (!ui.showChrome && ui.panel == null && !session.live) EdgeProgressBar(session.clock, Modifier.align(Alignment.BottomCenter))
        // Floating seek-bar thumbnail above the thumb while scrubbing; draw-only, no touches.
        if (!session.live) SeekPreviewOverlay(state = seekPreview, extractor = session.seekExtractor, durationProvider = { session.clock.dur },
            coverUrl = session.detail?.cover.orEmpty(), portraitVideo = isPortraitMedia(session))
        nextDrama.CountdownCard(!ui.locked, ui.panel != null, backdrop, Modifier.align(Alignment.Center).padding(horizontal = 24.dp))
        if (session.channelList) ChannelDrawer(session, ui, dims, ui.channelDrawer && !ui.locked, backdrop, Modifier.align(Alignment.CenterEnd))
        PanelHost(session, ui, enhance, nextDrama, dims, inPip, backdrop, onSwitchSeries, onCopyTitle)
    }
}

/** Comments: lanes under the top bar / cutout, never into the bottom controls. */
@Composable
private fun DanmakuLayer(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, inPip: Boolean) {
    val preview = ui.panel == PlayerPanel.Danmaku
    val ep = session.episode
    val rawTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    var top by remember { mutableStateOf(0.dp) }
    if (rawTop > top) top = rawTop
    if (inPip || session.channelList || !(preview || (ui.danmaku && ep != null && session.danmakuCapable))) return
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

/** Large tablets in landscape with a portrait drama: the episode list beside the video. */
@Composable
private fun PadDrawer(session: PlayerSession, ui: PlayerUi, onSwitchSeries: (String) -> Unit) {
    val d = session.detail ?: return
    val pc = IdjDarkColors
    Column(Modifier.width(340.dp).fillMaxHeight().background(Color(0xFF15181F)).border(1.dp, Color.White.copy(0.08f)).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(d.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            MiniButton("收起") { ui.padDrawerOpen = false }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f)) { EpisodesPanel(session, onPick = { session.select(it) }, onSeason = onSwitchSeries) }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(0.06f)).border(1.dp, Color.White.copy(0.09f), RoundedCornerShape(14.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("当前解码与音轨", color = Color.White.copy(0.6f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            val t = session.tags
            Text(listOfNotNull(t.res, t.range, t.codec, t.audio).joinToString(" · ").ifEmpty { "Media3 + FFmpeg 软解就绪" }, color = pc.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
