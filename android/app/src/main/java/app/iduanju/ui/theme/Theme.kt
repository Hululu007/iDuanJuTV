package app.iduanju.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 炭灰橙光主题：TV 深色优先——炭灰近黑底 + 暖橙强调 + 金橙点缀，高对比大字（见 TvSupport.TV_FONT_SCALE）；
 * 浅色为暖纸白 + 深橙的同族变体（手机 / 平板跟随系统，TV 恒深色，见 MainActivity）。
 * screens use these tokens instead of ad-hoc colours.
 */
@androidx.compose.runtime.Immutable
data class IdjColors(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val elevated: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val accentWarm: Color,
    val tertiary: Color,
    val glass: Color,
    val glassBorder: Color,
    val hairline: Color,
    val accentSoft: Color,
    val accentLine: Color,
    val onAccent: Color,
    val warmSoft: Color,
    val ok: Color,
    val okSoft: Color,
    val card: Color,
    val cardBorder: Color,
    val thumb: Color,
    val bar: Color,
    val sheet: Color,
    val rail: Color,
    val gold: Color,
    val silver: Color,
    val bronze: Color,
    val pin: Color,
    val dim: Color,
    val shadowSoft: Color,
    val shadowThumb: Color,
    val barShadow: Color,
    val ambientWarm: List<Color>,
    val ambientCool: List<Color>,
    /** Destructive actions, failures and the LIVE dot. */
    val danger: Color,
    val dangerSoft: Color,
    /**
     * TV 三层焦点环（TvSupport.drawTvFocusRing 唯一实现）：外暖橙光晕 / 中金橙实线 / 内深炭半透明分隔。
     * 去纯白：白环在浅色海报与白底选中行上会消失、且与炭灰底刺眼；三层皆暖色 / 深炭，
     * 深底、浅海报、橙色主按钮上都靠明暗差可辨。播放器压视频的白边不在此列（onMedia 分支保留）。
     */
    val focusOuter: Color,
    val focusMid: Color,
    val focusInner: Color,
) {
    fun rankColor(r: Int): Color = when (r) { 1 -> gold; 2 -> silver; 3 -> bronze; else -> tertiary }
}

private val Dark = IdjColors(
    // 炭灰橙光·深色（TV 主形态）：炭灰近黑底 + 暖橙 + 金橙，暖白字高对比
    dark = true,
    bg = Color(0xFF141414),
    surface = Color(0xFF1F1F1F),
    elevated = Color(0xFF2E2E2E),
    text = Color(0xFFF7F3EA),
    secondary = Color(0xFFCFC8BA),
    accent = Color(0xFFFF7A1A),
    accentWarm = Color(0xFFFFB03A),
    tertiary = Color(0x9EA79E8E),
    glass = Color(0x12F7F3EA),
    glassBorder = Color(0x33FFB03A),
    hairline = Color(0x1AF7F3EA),
    accentSoft = Color(0x33FF7A1A),
    accentLine = Color(0x8CFF7A1A),
    onAccent = Color(0xFF1F1405),
    warmSoft = Color(0x2EFFB03A),
    ok = Color(0xFF8FCB7A),
    okSoft = Color(0x268FCB7A),
    card = Color(0x14F7F3EA),
    cardBorder = Color(0x2EFFB03A),
    thumb = Color(0xFF3A342C),
    bar = Color(0xB81A1A1A),
    sheet = Color(0xFF1F1F1F),
    rail = Color(0x0FF7F3EA),
    gold = Color(0xFFF5B544),
    silver = Color(0xFFD8D2C4),
    bronze = Color(0xFFD08A4E),
    pin = Color(0xCC141414),
    dim = Color(0x8C0A0A0A),
    shadowSoft = Color(0x00000000),
    shadowThumb = Color(0x00000000),
    barShadow = Color(0x59000000),
    ambientWarm = listOf(Color(0x80B85A14), Color(0x405C3410)),
    ambientCool = listOf(Color(0x4D3A342C), Color(0x29262220)),
    danger = Color(0xFFFF8A70),
    dangerSoft = Color(0x33FF8A70),
    focusOuter = Color(0xFFFF7A1A),
    focusMid = Color(0xFFFFB03A),
    focusInner = Color(0xD1141414),
)

private val Light = IdjColors(
    // 炭灰橙光·浅色变体：暖纸白底 + 深橙 + 金棕字（不用冷近白）
    dark = false,
    bg = Color(0xFFFAF6EF),
    surface = Color(0xFFFFFDF8),
    elevated = Color(0xFFEFE6D8),
    text = Color(0xFF211A12),
    secondary = Color(0xFF6B5D4A),
    accent = Color(0xFFB84A08),
    accentWarm = Color(0xFF8F5A06),
    tertiary = Color(0xAD6B5D4A),
    glass = Color(0x14211A12),
    glassBorder = Color(0x338F5A06),
    hairline = Color(0x1A211A12),
    accentSoft = Color(0x24B84A08),
    accentLine = Color(0x73B84A08),
    onAccent = Color(0xFFFFF8EE),
    warmSoft = Color(0x2E8F5A06),
    ok = Color(0xFF3F7A2E),
    okSoft = Color(0x1F3F7A2E),
    card = Color(0xFFFFFDF8),
    cardBorder = Color(0x26211A12),
    thumb = Color(0xFFFFFDF8),
    bar = Color(0xCCFAF3E6),
    sheet = Color(0xFFFFFDF8),
    rail = Color(0x12211A12),
    gold = Color(0xFF8F5A06),
    silver = Color(0xFF7D7466),
    bronze = Color(0xFFA65E2E),
    pin = Color(0xCCFAF6EF),
    dim = Color(0x57211A12),
    shadowSoft = Color(0x14211A12),
    shadowThumb = Color(0x24211A12),
    barShadow = Color(0x26211A12),
    ambientWarm = listOf(Color(0x38FF7A1A), Color(0x1FB84A08)),
    ambientCool = listOf(Color(0x268F5A06), Color(0x146B5D4A)),
    danger = Color(0xFFB3261E),
    dangerSoft = Color(0x24B3261E),
    focusOuter = Color(0xFFD95F0E),
    focusMid = Color(0xFFC77400),
    focusInner = Color(0x8C211A12),
)

/** 主题风格：炭灰橙光（默认）与 Liquid Glass 液态玻璃并存，设置里切换、持久化。 */
enum class IdjThemeStyle(val id: String, val label: String) {
    CharcoalOrange("charcoal_orange", "炭灰橙光"),
    LiquidGlass("liquid_glass", "Liquid Glass 液态玻璃");
    companion object { fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: CharcoalOrange }
}

private val LiquidDark = IdjColors(
    // Liquid Glass·深色（TV 主形态）：深海蓝黑底 + 半透明玻璃面 + 青蓝强调，焦点环青/冰蓝/深蓝无白边
    dark = true,
    bg = Color(0xFF0A1420), surface = Color(0xFF122334), elevated = Color(0xFF1B3448),
    text = Color(0xFFF2F8FF), secondary = Color(0xFFB9CFE2), accent = Color(0xFF38BDF8),
    accentWarm = Color(0xFF7DD3FC), tertiary = Color(0x9E93AEC2), glass = Color(0x2E7DD3FC),
    glassBorder = Color(0x407DD3FC), hairline = Color(0x1F7DD3FC), accentSoft = Color(0x3338BDF8),
    accentLine = Color(0x8C38BDF8), onAccent = Color(0xFF04263B), warmSoft = Color(0x2E7DD3FC),
    ok = Color(0xFF6EE7B7), okSoft = Color(0x266EE7B7), card = Color(0x1F7DD3FC),
    cardBorder = Color(0x337DD3FC), thumb = Color(0xFF1B3448), bar = Color(0xB80E1E2E),
    sheet = Color(0xFF122334), rail = Color(0x147DD3FC), gold = Color(0xFFF5B544),
    silver = Color(0xFFD8E6F2), bronze = Color(0xFFD08A4E), pin = Color(0xCC0A1420),
    dim = Color(0x8C050B12), shadowSoft = Color(0x00000000), shadowThumb = Color(0x00000000),
    barShadow = Color(0x59000000), ambientWarm = listOf(Color(0x8038BDF8), Color(0x401E5A7A)),
    ambientCool = listOf(Color(0x4D2563EB), Color(0x291E3A5F)), danger = Color(0xFFFF8A70),
    dangerSoft = Color(0x33FF8A70), focusOuter = Color(0xFF38BDF8), focusMid = Color(0xFF7DD3FC),
    focusInner = Color(0xD10A1420),
)

private val LiquidLight = IdjColors(
    // Liquid Glass·浅色变体（手机跟随系统）：冰蓝白底 + 深青强调
    dark = false,
    bg = Color(0xFFEEF6FC), surface = Color(0xFFFFFFFF), elevated = Color(0xFFDCEEF9),
    text = Color(0xFF0C2436), secondary = Color(0xFF47657C), accent = Color(0xFF0284C7),
    accentWarm = Color(0xFF0369A1), tertiary = Color(0xAD47657C), glass = Color(0x1F38BDF8),
    glassBorder = Color(0x400284C7), hairline = Color(0x1F0284C7), accentSoft = Color(0x240284C7),
    accentLine = Color(0x730284C7), onAccent = Color(0xFFFFFFFF), warmSoft = Color(0x2E38BDF8),
    ok = Color(0xFF2E7D5B), okSoft = Color(0x1F2E7D5B), card = Color(0xFFFFFFFF),
    cardBorder = Color(0x260284C7), thumb = Color(0xFFFFFFFF), bar = Color(0xCCEEF6FC),
    sheet = Color(0xFFFFFFFF), rail = Color(0x1438BDF8), gold = Color(0xFF8F5A06),
    silver = Color(0xFF6B8296), bronze = Color(0xFFA65E2E), pin = Color(0xCCEEF6FC),
    dim = Color(0x570C2436), shadowSoft = Color(0x140C2436), shadowThumb = Color(0x240C2436),
    barShadow = Color(0x260C2436), ambientWarm = listOf(Color(0x3838BDF8), Color(0x1F0284C7)),
    ambientCool = listOf(Color(0x267DD3FC), Color(0x1438BDF8)), danger = Color(0xFFB3261E),
    dangerSoft = Color(0x24B3261E), focusOuter = Color(0xFF0284C7), focusMid = Color(0xFF0EA5E9),
    focusInner = Color(0x8C0C2436),
)

val LocalIdjColors = staticCompositionLocalOf { Dark }

/** The player, image viewer and readers stay dark: wrap them in `IdjTheme(dark = true)`. */
@Composable
fun IdjTheme(dark: Boolean = isSystemInDarkTheme(), style: IdjThemeStyle = IdjThemeStyle.CharcoalOrange, content: @Composable () -> Unit) {
    val colors = when (style) {
        IdjThemeStyle.CharcoalOrange -> if (dark) Dark else Light
        IdjThemeStyle.LiquidGlass -> if (dark) LiquidDark else LiquidLight
    }
    val scheme = if (dark) darkColorScheme(
        primary = colors.accent, onPrimary = colors.onAccent, background = colors.bg,
        surface = colors.surface, onBackground = colors.text, onSurface = colors.text,
        secondary = colors.secondary, error = colors.danger, surfaceContainer = colors.sheet, surfaceContainerLow = colors.sheet,
        surfaceContainerHigh = colors.sheet, outline = colors.glassBorder, outlineVariant = colors.hairline,
    ) else lightColorScheme(
        primary = colors.accent, onPrimary = colors.onAccent, background = colors.bg,
        surface = colors.surface, onBackground = colors.text, onSurface = colors.text,
        secondary = colors.secondary, error = colors.danger, surfaceContainer = colors.sheet, surfaceContainerLow = colors.sheet,
        surfaceContainerHigh = colors.sheet, outline = colors.glassBorder, outlineVariant = colors.hairline,
    )
    CompositionLocalProvider(LocalIdjColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

val IdjThemeColors: IdjColors
    @Composable get() = LocalIdjColors.current

/** The player always renders on black with the dark palette (spec `.pl`), whatever the app theme is. */
val IdjDarkColors: IdjColors get() = Dark
