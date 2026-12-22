package app.iduanju.ui.profile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import app.iduanju.ui.components.LocalTvMode
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.BackButton
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.DSNavBar
import app.iduanju.ui.components.pressWash
import app.iduanju.ui.components.rowClick
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.components.tvFocusMount
import app.iduanju.ui.components.rememberTvFocusLanding
import app.iduanju.ui.components.GlassSwitch
import app.iduanju.ui.components.GlassTextButton
import app.iduanju.ui.components.Hairline
import app.iduanju.ui.components.dsCard
import app.iduanju.ui.components.dsPinned
import app.iduanju.ui.components.rememberHaptics
import app.iduanju.ui.theme.IdjThemeColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/** Shared building blocks for 我的 / 片源管理 / 插件 — iOS grouped rows (ProfileView.link, SourcesView.group). */

/**
 * Sub-page frame: [content] fills the page and scrolls under one pinned header, a [DSNavBar] on the iOS pinned glass
 * (page colour over a single blur + hairline) that fades in once [pinned]. [content] gets the header height as its top
 * inset. With [under] false the content starts below the header instead (pull-to-refresh pages).
 */
@Composable
internal fun SubPage(
    title: String, onBack: () -> Unit, pinned: () -> Boolean, under: Boolean = true, trailing: @Composable () -> Unit = {},
    tvBackFocus: FocusRequester? = null, tvInitialFocus: FocusRequester? = null,
    tvBackUp: FocusRequester? = null, tvBackDown: FocusRequester? = null,
    /** 页面内容首项初始焦点的挂载 key；与 [tvInitialFocus] 必须成对传，缺一不落点。 */
    tvInitialFocusKey: String? = null,
    content: @Composable BoxScope.(top: Dp) -> Unit,
) {
    val haze = remember { HazeState() }
    val latest by rememberUpdatedState(pinned)
    val on by remember { derivedStateOf { latest() } }
    // TV：进入子页把初始焦点放到页面传的内容首项，方向键立刻有可见焦点环（手机端不请求，行为不变）。
    // 等待目标节点真正挂载后再请求，替代固定 delay(160) 盲请求（慢盒子首帧常超过 160ms）。
    val isTv = LocalTvMode.current
    val headerFocus = tvBackFocus ?: remember { FocusRequester() }
    val landing = rememberTvFocusLanding("settings:$title")
    // TV 不渲染返回三角（BackButton 在 TV 直接 return），挂在它上面的 tvFocusMount / focusRequester
    // 永远不组合：拿返回键当初始落点只会白等满超时且无焦点。初始落点必须由页面传内容首项
    // （tvInitialFocus + tvInitialFocusKey，且该行登记了同名 mount）；没传就不等、不抢。
    val initialFocus = tvInitialFocus
    val initialKey = tvInitialFocusKey
    LaunchedEffect(isTv, initialFocus, initialKey) {
        if (!isTv || initialFocus == null || initialKey == null) return@LaunchedEffect
        landing.await(initialKey, initialFocus)
    }
    if (under) Box(Modifier.fillMaxSize().background(IdjThemeColors.bg)) {
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 44.dp
        Box(Modifier.fillMaxSize().then(if (!isTv && android.os.Build.VERSION.SDK_INT >= 31) Modifier.hazeSource(haze) else Modifier)) { content(top) }
        SubPageHeader(title, onBack, on, haze, trailing, headerFocus, tvBackUp, tvBackDown)
    } else Column(Modifier.fillMaxSize().background(IdjThemeColors.bg)) {
        SubPageHeader(title, onBack, on, null, trailing, headerFocus, tvBackUp, tvBackDown)
        Box(Modifier.fillMaxWidth().weight(1f)) { content(0.dp) }
    }
}

@Composable
private fun SubPageHeader(
    title: String, onBack: () -> Unit, pinned: Boolean, haze: HazeState?, trailing: @Composable () -> Unit,
    tvFocus: FocusRequester? = null, tvUp: FocusRequester? = null, tvDown: FocusRequester? = null,
) =
    // The empty pointer input keeps taps on the bar from reaching the rows scrolling under it.
    Box(Modifier.fillMaxWidth().dsPinned(pinned, haze).pointerInput(Unit) {}.statusBarsPadding()) {
        DSNavBar(title, leading = {
            val navModifier = if (tvFocus != null) Modifier.tvFocusMount("settings:back", tvFocus).focusRequester(tvFocus).focusProperties {
                if (tvUp != null) up = tvUp
                if (tvDown != null) down = tvDown
            } else Modifier
            BackButton(modifier = navModifier, onClick = onBack)
        }, trailing = trailing)
    }

/** Sub-page scaffold: back button + centred title on the pinned glass header, scrolling column below. */
@Composable
internal fun SettingsPage(
    title: String, onBack: () -> Unit, tvBackFocus: FocusRequester? = null, tvBackUp: FocusRequester? = null,
    tvBackDown: FocusRequester? = null, tvInitialFocus: FocusRequester? = null,
    /** 与 [tvInitialFocus] 成对的挂载 key；不透传时 SubPage 只能拿返回键 key 等，永远等不到。 */
    tvInitialFocusKey: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    // TV（10-foot / FongMi leanback 风格）：更宽的页边距、更松的组间距；手机保持原样。
    val isTv = LocalTvMode.current
    SubPage(title, onBack, { scroll.value > 4 }, tvBackFocus = tvBackFocus,
        tvBackUp = tvBackUp, tvBackDown = tvBackDown, tvInitialFocus = tvInitialFocus,
        tvInitialFocusKey = tvInitialFocusKey) { top ->
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal = if (isTv) 24.dp else 16.dp)
                .padding(top = top + 12.dp, bottom = 40.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 20.dp else 18.dp),
            content = content,
        )
    }
}

/** [SettingsPage] for pages with many groups: each group is one lazy item. */
@Composable
internal fun SettingsListPage(
    title: String, onBack: () -> Unit, spacing: Dp = 18.dp,
    tvBackFocus: FocusRequester? = null, tvInitialFocus: FocusRequester? = null,
    tvBackUp: FocusRequester? = null, tvBackDown: FocusRequester? = null,
    tvInitialFocusKey: String? = null,
    tvBottomInset: Dp = 0.dp, content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // TV：24dp 页边距 + 组间距加 4dp（10-foot 阅读距离）；手机保持原样。
    val isTv = LocalTvMode.current
    SubPage(title, onBack, { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 4 },
        tvBackFocus = tvBackFocus, tvInitialFocus = tvInitialFocus,
        tvBackUp = tvBackUp, tvBackDown = tvBackDown, tvInitialFocusKey = tvInitialFocusKey) { top ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding(), list,
            PaddingValues(start = if (isTv) 24.dp else 16.dp, end = if (isTv) 24.dp else 16.dp, top = top + 12.dp, bottom = bottom + 40.dp + if (isTv) tvBottomInset else 0.dp),
            verticalArrangement = Arrangement.spacedBy(if (isTv) spacing + 4.dp else spacing), content = content,
        )
    }
}

/** iOS SourcesView.group: small grey caption, then a rounded card of rows with inset hairlines. */
@Composable
internal fun Group(title: String? = null, footer: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    val c = IdjThemeColors
    // TV：分组标题/脚注按 10-foot 尺寸放大；手机保持原样。
    val isTv = LocalTvMode.current
    Column(verticalArrangement = Arrangement.spacedBy(if (isTv) 10.dp else 8.dp)) {
        title?.let { Text(it, color = c.secondary, fontSize = if (isTv) 15.sp else 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp).semantics { heading() }) }
        Column(Modifier.fillMaxWidth().dsCard(18.dp), content = rows)
        footer?.let { Text(it, color = c.secondary, fontSize = if (isTv) 14.sp else 12.sp, lineHeight = if (isTv) 19.sp else 17.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
    }
}

@Composable
internal fun RowDivider() {
    // TV 行内：18dp 边距 + 24dp 图标 + 16dp 间隔 = 58dp；手机保持 50dp。
    val isTv = LocalTvMode.current
    Hairline(Modifier.padding(start = if (isTv) 58.dp else 50.dp))
}

/** iOS ProfileView.link: icon · title · trailing secondary text · chevron. */
@Composable
internal fun LinkRow(
    title: String, icon: ImageVector?, trailing: String? = null, sub: String? = null, tint: Color? = null,
    focusRequester: FocusRequester? = null, focusUp: FocusRequester? = null, focusDown: FocusRequester? = null,
    onTvFocus: (() -> Unit)? = null, anchorKey: String? = null, onClick: () -> Unit,
) {
    val c = IdjThemeColors
    // TV（FongMi leanback 设置风格）：通栏卡片、行高 ≥56dp、正文 18sp、左右 18dp；手机保持原样。
    val isTv = LocalTvMode.current
    val tvModifier = if (isTv) Modifier.padding(horizontal = 8.dp, vertical = 4.dp).clip(CircleShape) else Modifier
    Row(Modifier.fillMaxWidth().then(tvModifier)
        // anchorKey 只登记「已挂载」，供焦点落点工具等待节点真正组合；不影响焦点链。
        // 必须同时有 focusRequester：登记靠的是请求器身份，没有请求器的 key 会让 await 空等。
        .then(if (isTv && anchorKey != null && focusRequester != null) Modifier.tvFocusMount(anchorKey, focusRequester) else Modifier)
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        // 方向规则必须写在 focusable 之前；rowClick → tvRemoteClick 会在内部创建焦点节点。
        .rowClick(focusUp = focusUp, focusDown = focusDown, onClick = onClick)
        .onFocusChanged { if (isTv && it.isFocused) onTvFocus?.invoke() }
        .heightIn(min = if (isTv) 56.dp else 50.dp)
        .padding(horizontal = if (isTv) 18.dp else 14.dp, vertical = if (isTv) 14.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = tint ?: c.text, modifier = Modifier.size(if (isTv) 24.dp else 22.dp)); Spacer(Modifier.width(if (isTv) 16.dp else 14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, color = tint ?: c.text, fontSize = if (isTv) 18.sp else 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, color = c.secondary, fontSize = if (isTv) 14.sp else 12.sp, lineHeight = if (isTv) 18.sp else 16.sp, modifier = Modifier.padding(top = 2.dp)) }
        }
        trailing?.let { Text(it, color = c.secondary, fontSize = if (isTv) 16.sp else 14.sp, maxLines = 1, modifier = Modifier.padding(start = 8.dp)) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.secondary, modifier = Modifier.size(if (isTv) 22.dp else 20.dp))
    }
}

/** iOS Toggle row with icon, title and caption; the whole row toggles. */
@Composable
internal fun SwitchRow(
    title: String, icon: ImageVector?, sub: String?, on: Boolean, onChange: (Boolean) -> Unit,
    focusRequester: FocusRequester? = null, focusUp: FocusRequester? = null, focusDown: FocusRequester? = null,
    anchorKey: String? = null,
) {
    val c = IdjThemeColors
    val haptics = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    // TV：与 LinkRow 同一 10-foot 规格（≥56dp / 18sp）；手机保持原样。
    val isTv = LocalTvMode.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (isTv && anchorKey != null && focusRequester != null) Modifier.tvFocusMount(anchorKey, focusRequester) else Modifier)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // 方向规则必须在焦点节点之前：toggleable 自带 focusable，写在其后的 focusProperties 会落空。
            .then(if (focusUp != null || focusDown != null) Modifier.focusProperties {
                if (focusUp != null) up = focusUp
                if (focusDown != null) down = focusDown
            } else Modifier)
            .tvFocusHighlight().pressWash(src).toggleable(on, src, null, role = Role.Switch) { haptics.toggle(it); onChange(it) }
            .heightIn(min = if (isTv) 56.dp else 50.dp)
            .padding(horizontal = if (isTv) 18.dp else 14.dp, vertical = if (isTv) 14.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = c.text, modifier = Modifier.size(if (isTv) 24.dp else 22.dp)); Spacer(Modifier.width(if (isTv) 16.dp else 14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = if (isTv) 18.sp else 16.sp)
            sub?.let { Text(it, color = c.secondary, fontSize = if (isTv) 14.sp else 12.sp, lineHeight = if (isTv) 18.sp else 16.sp, modifier = Modifier.padding(top = 2.dp)) }
        }
        Spacer(Modifier.width(10.dp))
        GlassSwitch(on, null)
    }
}

/** Small grey capsule tag ("内置", "漫画", "18+"). */
@Composable
internal fun Tag(text: String) {
    val c = IdjThemeColors
    // TV：标签在 10-foot 距离可读；手机保持原样。
    val isTv = LocalTvMode.current
    Text(text, color = c.secondary, fontSize = if (isTv) 12.sp else 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(c.glass).padding(horizontal = if (isTv) 10.dp else 8.dp, vertical = if (isTv) 4.dp else 3.dp))
}

@Composable
internal fun Note(text: String?, error: Boolean = false) {
    text ?: return
    val c = IdjThemeColors
    Text(text, color = if (error) c.accentWarm else c.accent, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
internal fun TextAction(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    GlassTextButton(text, modifier = modifier, enabled = enabled, onClick = onClick)

internal object ProfileIcons {
    val history = Icons.Outlined.History
    val star = Icons.Outlined.StarOutline
    val heart = Icons.Outlined.FavoriteBorder
    val telegram = Icons.Outlined.Send
    val manga = Icons.AutoMirrored.Outlined.MenuBook
    val download = Icons.Outlined.Download
    val sources = Icons.Outlined.Layers
    val plugin = Icons.Outlined.Extension
    val license = Icons.Outlined.Description
    val update = Icons.Outlined.SystemUpdate
        val key = Icons.Outlined.Key
    val photos = Icons.Outlined.PhotoLibrary
    val trash = Icons.Outlined.Delete
    val play = Icons.Outlined.SmartDisplay
    val film = Icons.Outlined.Movie
    val globe = Icons.Outlined.Language
    val link = Icons.Outlined.Link
    val file = Icons.Outlined.NoteAdd
    val paste = Icons.Outlined.ContentPaste
    val sync = Icons.Outlined.Sync
    val add = Icons.Outlined.AddCircleOutline
    val server = Icons.Outlined.Dns
    val adblock = Icons.Outlined.Block
    val device = Icons.Outlined.PhoneAndroid
    val block = Icons.Outlined.Block
}
