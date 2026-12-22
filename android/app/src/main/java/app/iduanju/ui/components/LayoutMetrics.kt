package app.iduanju.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class SizeTier { Compact, Medium, Expanded }

/**
 * Unified responsive layout metrics shared across phone, foldable, split-screen, and Android Pad.
 * Breakpoints match iOS `LayoutMetrics` (Compact < 600, Medium 600..<840, Expanded >= 840).
 *
 * Tablet portrait (≈800×1280) lands in Medium, tablet landscape (≈1280×800 minus the rail) in Expanded.
 */
@Immutable
data class LayoutMetrics(
    val widthDp: Int,
    val heightDp: Int,
    val smallestWidthDp: Int,
    /** 电视（遥控器 / 10-foot UI）：列数更少、卡片更大、间距更宽。 */
    val tv: Boolean = false,
) {
    val tier: SizeTier
        get() = when {
            widthDp >= 840 -> SizeTier.Expanded
            widthDp >= 600 -> SizeTier.Medium
            else -> SizeTier.Compact
        }

    val isTablet: Boolean get() = smallestWidthDp >= 600
    val isLandscape: Boolean get() = widthDp > heightDp
    /** 电视一律用侧边导航栏：底部悬浮 dock 在遥控焦点下不易发现。 */
    val useRail: Boolean get() = tv || widthDp >= 840
    /** Tablet held in portrait (600..839 wide). */
    val isTabletPortrait: Boolean get() = isTablet && tier == SizeTier.Medium
    /** Tablet landscape / desktop width. */
    val isTabletLandscape: Boolean get() = isTablet && tier == SizeTier.Expanded

    /** Horizontal page gutter: 16 phone, 24 tablet portrait, 28 tablet landscape, 40 on TV.
     *  过扫描安全边距：非根页左右都用它（TV 40）；根页右缘也用它（TV 右 40）。 */
    val pagePadding: Dp
        get() = when {
            tv -> 40.dp
            tier == SizeTier.Expanded -> 28.dp
            tier == SizeTier.Medium -> 24.dp
            else -> 16.dp
        }

    /** 根页左缘统一值（切页签左边缘不跳）：TV 侧栏 84dp 已挡住左过扫描，内容左内缩 24；
     *  非 TV 无侧栏语义，与 [pagePadding] 一致。960dp 基准下内容宽 876，左 24 + 右 40。 */
    val rootStartPadding: Dp get() = if (tv) 24.dp else pagePadding

    /** 非根页上下安全边距：TV 28（540dp 高的约 5% 过扫描），其余档位随页边距收一档。 */
    val pageVerticalPadding: Dp
        get() = when {
            tv -> 28.dp
            tier == SizeTier.Expanded -> 24.dp
            tier == SizeTier.Medium -> 20.dp
            else -> 16.dp
        }

    /** 海报墙列间距：TV 14（左 24 + 右 40 + 4×14，5 列卡宽约 151dp）；其余 10。 */
    val posterGridGap: Dp get() = if (tv) 14.dp else 10.dp

    /** 焦点环贴边留白：环外扩 2dp + 聚焦放大 1.03（海报卡高约 240dp，上下各约 3.6dp），
     *  横排/海报墙 contentPadding 上下至少留 6dp 环才不被容器裁掉；非 TV 保留旧 2dp。 */
    val focusRingInset: Dp get() = if (tv) 6.dp else 2.dp

    /** Portrait poster grid columns (home, category, manga, TVBox, library, search results). */
    val posterCols: Int
        get() = when {
            // 电视 1080p 通常是 960dp 宽：按手机/平板算会排出 7 列，远看不清，这里压到 5/6 列以内。
            tv && widthDp >= 1200 -> 6
            tv && widthDp >= 800 -> 5
            tv -> 4
            widthDp >= 1100 -> 7
            widthDp >= 840 -> 6
            widthDp >= 600 -> 5
            else -> 3
        }

    /** Landscape / wide card grid columns (search hot list, landscape feeds). */
    val wideCardCols: Int
        get() = when {
            tv && widthDp >= 1200 -> 4
            tv -> 3
            widthDp >= 840 -> 4
            widthDp >= 600 -> 3
            else -> 2
        }

    /** Columns of compact list rows (search rank list, history) so tablet rows never stretch edge to edge. */
    val listCols: Int
        get() = when {
            tv && widthDp >= 1200 -> 3
            tv -> 2
            widthDp >= 1000 -> 3
            widthDp >= 600 -> 2
            else -> 1
        }

    /** Episode selector grid columns inside detail and player sheets. */
    val episodeCols: Int
        get() = when {
            tv && widthDp >= 1100 -> 10
            tv && widthDp >= 800 -> 8
            tv -> 6
            widthDp >= 1100 -> 12
            widthDp >= 840 -> 10
            widthDp >= 600 -> 8
            else -> 6
        }

    /** Horizontal shelf poster card width (home 热播榜 / 推荐榜 / 新剧榜 …). */
    val shelfCardWidth: Dp
        get() = when {
            // 960dp 基准：横排卡 160→150，与海报墙 5 列卡宽（约 151）对齐，一屏 5 张整卡 + 第 6 张露头。
            tv -> if (widthDp >= 1200) 176.dp else 150.dp
            tier == SizeTier.Expanded -> 146.dp
            tier == SizeTier.Medium -> 132.dp
            else -> 112.dp
        }

    /** How many items a horizontal shelf shows before 「更多」. */
    val shelfItemCount: Int
        get() = if (tv || isTablet || tier != SizeTier.Compact) 16 else 12

    /** 继续观看 card width. */
    val continueCardWidth: Dp get() = when {
        tv -> 340.dp
        tier == SizeTier.Compact -> 296.dp
        else -> 280.dp
    }

    val detailMaxWidth: Dp
        get() = when (tier) {
            SizeTier.Compact -> Dp.Unspecified
            SizeTier.Medium -> 760.dp
            SizeTier.Expanded -> 900.dp
        }
    val readerMaxWidth: Dp get() = if (tier == SizeTier.Compact) Dp.Unspecified else 720.dp
}

val LocalLayoutMetrics = staticCompositionLocalOf {
    LayoutMetrics(widthDp = 390, heightDp = 844, smallestWidthDp = 390)
}
