package app.iduanju.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.iduanju.ui.theme.IdjThemeColors

// Android TV / 遥控器适配的公共件（手机端不受影响：所有 TV 行为都以 LocalTvMode 为开关）。

/**
 * 是否运行在电视环境：先看 uiMode 的 TELEVISION 位，再兜底看 Leanback 系统特性。
 * 电视盒子（部分国产品牌）只报 FEATURE_LEANBACK，所以两条判据都要看。
 */
fun isTelevision(context: Context): Boolean {
    val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    if (mode == Configuration.UI_MODE_TYPE_TELEVISION) return true
    return runCatching { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }.getOrDefault(false)
}

/**
 * 当前是否电视形态。由 MainActivity 在根部按 [isTelevision] 提供；
 * 默认 false，所以任何没有显式提供的地方都保持手机行为。
 */
val LocalTvMode = staticCompositionLocalOf { false }

/** 电视上把字体整体放大的倍数（10-foot UI）：只动 sp，不动 dp 间距，布局不会被挤变形。 */
const val TV_FONT_SCALE = 1.12f

/**
 * 遥控焦点高亮：聚焦时加一圈强调色描边并轻微放大。
 *
 * 只对 TV 生效（非 TV 直接返回自身），所以手机端零成本。必须写在 clickable / selectable /
 * toggleable 之前——onFocusChanged 只能观察到链上排在它后面的 focus target。
 */
fun Modifier.tvFocusHighlight(
    enabled: Boolean = true,
    scale: Float = 1.03f,
    radius: Dp = 14.dp,
    ringWidth: Dp = 2.dp,
    fillAlpha: Float = 0.16f,
): Modifier = composed {
    if (!enabled || !LocalTvMode.current) return@composed this
    val c = IdjThemeColors
    // 契约 R4：聚焦填充必须与默认填充可分辨——环色对浅色填充和深色面板很难同时达标，
    // 所以聚焦时把填充翻成主题色的浅色 wash，环用配对的主题色，两条独立线索同时成立。
    val focusedFill = c.accent.copy(alpha = fillAlpha)
    // 三层焦点环去纯白（炭灰橙光）：外暖橙光晕 + 中金橙实线 + 内深炭半透明分隔，
    // 色值统一走 Theme 的 focusOuter/focusMid/focusInner token，深 / 浅主题各一份；
    // 白环在浅色海报、白底选中行上会消失，暖橙 / 金橙 / 深炭靠明暗差在各底色上都可分辨。
    val midRing = c.focusMid
    val innerRing = c.focusInner
    val accentRing = c.focusOuter
    val shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(radius)
    var focused by remember { mutableStateOf(false) }
    val grow = animateFloatAsState(if (focused) scale else 1f, label = "tvFocusScale")
    this
        // 高亮必须先观察焦点：onFocusChanged 只能看到链上排在它后面的焦点节点。
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer {
            scaleX = grow.value
            scaleY = grow.value
        }
        .drawWithContent {
            if (focused) drawRoundRect(focusedFill, cornerRadius = CornerRadius(radius.toPx()))
            drawContent()
            if (!focused) return@drawWithContent
            drawTvFocusRing(shape, accentRing, midRing, innerRing, ringWidth.toPx())
        }
}

/**
 * 远距离可辨的三层焦点环（绘制在内容层之上，不受内部 clip / background 遮挡）：
 * 外圈暖橙光晕 + 中圈金橙实线 + 内圈深炭半透明分隔线（去纯白，见 Theme.focus* token）。
 * 只负责绘制，不创建焦点节点（契约 R2 / §8.14）。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTvFocusRing(
    shape: Shape,
    accent: Color,
    mid: Color,
    inner: Color,
    ringWidthPx: Float,
) {
    val outerPad = 2.dp.toPx()
    val outerStroke = (ringWidthPx * 1.6f).coerceAtLeast(2.4.dp.toPx())
    // createOutline 只读取 layoutDirection（形状是左右对称的圆角矩形），布局方向用默认 LTR 避免镜像偏差。
    val ltr = androidx.compose.ui.unit.LayoutDirection.Ltr
    val outerOutline = shape.createOutline(
        Size(size.width + outerPad * 2f, size.height + outerPad * 2f),
        ltr,
        this,
    )
    translate(-outerPad, -outerPad) {
        drawOutline(outerOutline, color = accent.copy(alpha = accent.alpha * 0.92f), style = Stroke(width = outerStroke))
    }

    drawOutline(shape.createOutline(size, ltr, this), color = mid, style = Stroke(width = ringWidthPx))

    val innerPad = ringWidthPx * 0.8f
    if (size.width > innerPad * 4f && size.height > innerPad * 4f) {
        val innerOutline = shape.createOutline(
            Size(size.width - innerPad * 2f, size.height - innerPad * 2f),
            ltr,
            this,
        )
        translate(innerPad, innerPad) {
            drawOutline(innerOutline, color = inner, style = Stroke(width = (ringWidthPx * 0.55f).coerceAtLeast(1.2.dp.toPx())))
        }
    }
}

/**
 * 长按动作的遥控替代：焦点在节点上时按「菜单」键等价于长按。
 * 没有菜单键的遥控器由各页面提供的可见按钮兜底（见 [TvActionChip]）。
 */
fun Modifier.tvLongPressKey(
    enabled: Boolean = true,
    onLongPress: () -> Unit,
): Modifier = composed {
    if (!enabled || !LocalTvMode.current) return@composed this
    val latest by rememberUpdatedState(onLongPress)
    this.onKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
            latest()
            true
        } else false
    }
}

/**
 * 直播频道行的 TV 遥控动作：短按 OK = 播放，长按 OK = 收藏 / 取消收藏。
 * 手机端不启用；焦点规则与 [tvFocusHighlight] 相同——modifier 链必须为
 * `.tvFocusHighlight().focusable().onKeyEvent(...).semantics(...)`。
 */
fun Modifier.tvLongPressOkFavorite(
    onClick: () -> Unit,
    onLongPress: () -> Unit,
): Modifier = composed {
    if (!LocalTvMode.current) return@composed this
    val latestPlay by rememberUpdatedState(onClick)
    val latestFavorite by rememberUpdatedState(onLongPress)
    // KeyDown 的 repeatCount：0 = 第一次按下；>0 = 系统长按后开始重复。
    var pressRepeatCount by remember { mutableStateOf(-1) }
    var longPressFired by remember { mutableStateOf(false) }
    // 每次按下 + 释放成对记账：只有本节点处理过的 KeyUp 才吞，其余按键原样交给焦点系统。
    val keyGuard = remember { TvKeyPressGuard() }
    this
        .focusable()
        .onKeyEvent { e ->
            when (e.type) {
                KeyEventType.KeyDown -> when (e.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                    AndroidKeyEvent.KEYCODE_BUTTON_A -> {
                        if (e.nativeKeyEvent.repeatCount == 0) {
                            pressRepeatCount = 0
                            longPressFired = false
                            keyGuard.onDown(e.nativeKeyEvent)
                            false
                        } else {
                            if (!longPressFired) {
                                longPressFired = true
                                latestFavorite()
                            }
                            true
                        }
                    }
                    else -> false
                }
                KeyEventType.KeyUp -> when (e.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                    AndroidKeyEvent.KEYCODE_BUTTON_A -> {
                        if (!longPressFired) latestPlay()
                        pressRepeatCount = -1
                        longPressFired = false
                        keyGuard.onUp(e.nativeKeyEvent)
                        // 本节点在 KeyDown 时返回 false（不认领），KeyUp 也必须放行：
                        // 否则同一条链上父节点（例如外层 tvRemoteClick）永远收不到配对的释放，
                        // 它的记账会一直停在「按下中」。
                        false
                    }
                    else -> false
                }
                else -> false
            }
        }
        .semantics { role = Role.Button }
}

/**
 * 电视上替代「长按删除」这类纯手势入口的小按钮：黑底圆形图标，可获得遥控焦点。
 * 非 TV 环境不渲染任何东西，调用处可以无条件写。
 */
@Composable
fun TvActionChip(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFFF7F3EA),
    size: Dp = 36.dp,
    onClick: () -> Unit,
) {
    if (!LocalTvMode.current) return
    Box(
        modifier.size(size).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Color(0xFFFFB03A).copy(alpha = 0.45f), CircleShape)
            .pressClick(0.92f, label = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(size * 0.5f), tint = tint)
    }
}

/**
 * 遥控确认键的按下 / 释放记账。
 *
 * 一个按键从按下到释放会被同一条修饰链上的多个 `onKeyEvent` 依次看到（高亮、业务、外层容器）。
 * 旧做法是每个节点各用一个 280ms 时间窗去重，低端盒子掉帧时时间窗会失效（重复触发），
 * 长按又会把一次确认变成多次激活。这里按 `(deviceId, keyCode)` 记录「本节点处理过的那次按下」，
 * 释放时只有配对成功才返回 true（吞掉），其余按键完整交还给焦点系统，不影响方向键与其它控件。
 */
internal class TvKeyPressGuard {
    private var pressed: Pair<Int, Int>? = null

    /** 记下一次新的按下；[repeatCount] > 0 是系统长按重复，不覆盖原始按下。 */
    fun onDown(event: AndroidKeyEvent) {
        if (event.repeatCount == 0) pressed = event.deviceId to event.keyCode
    }

    /** 释放：与记录的按下配对则返回 true（本节点已处理，需吞掉 KeyUp），并清空记录。 */
    fun onUp(event: AndroidKeyEvent): Boolean {
        val match = pressed == (event.deviceId to event.keyCode)
        if (match) pressed = null
        return match
    }

    /** 是否仍有一次按下没有释放（弹层 / 页面切换时用来判断是否处于长按中）。 */
    fun isHolding(): Boolean = pressed != null
}
