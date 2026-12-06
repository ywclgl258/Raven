package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.MANGA_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.VIDEO_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.resolveGridColumns
import com.raven.app.core.designsystem.component.resolveMaxGridColumns

/**
 * HarmonyOS Design responsive horizontal width breakpoints (`xs` / `sm` / `md` / `lg`).
 */
enum class RavenBreakpoint {
    XS,
    SM,
    MD,
    LG,
}

/**
 * Adaptive window width classes aligned with Raven v3.1 / Material 3 multi-device breakpoints:
 * - [COMPACT]: `< 600dp` (phone portrait)
 * - [MEDIUM]: `600..839dp` (unfolded foldable / small tablet)
 * - [EXPANDED]: `840..1199dp` (tablet landscape / large foldable)
 * - [LARGE]: `1200..1599dp` (desktop / wide tablet)
 * - [EXTRA_LARGE]: `>= 1600dp` (ultra-wide desktop / external display)
 */
enum class RavenWindowClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
    LARGE,
    EXTRA_LARGE,
}

/**
 * Adaptive window height classes for vertical degradation rules:
 * - [SHORT]: `< 480dp` (landscape phones / shallow split-screen)
 * - [NORMAL]: `480..719dp` (compact tablets / split-screen)
 * - [TALL]: `>= 720dp` (phone portrait / full tablet / desktop)
 */
enum class RavenHeightClass {
    SHORT,
    NORMAL,
    TALL,
}

/** Resolves [RavenHeightClass] for [heightDp] (`<480` SHORT, `480..719` NORMAL, `>=720` TALL). */
fun resolveRavenHeightClass(heightDp: Int): RavenHeightClass = when {
    heightDp < RavenLayout.HEIGHT_SHORT_MAX_DP -> RavenHeightClass.SHORT
    heightDp < RavenLayout.HEIGHT_NORMAL_MAX_DP -> RavenHeightClass.NORMAL
    else -> RavenHeightClass.TALL
}

/**
 * Responsive grid metrics (`columns`, `margin`, `gutter`, and adaptive media grid counts)
 * mapped from [RavenBreakpoint].
 */
@Immutable
data class RavenGridSpec(
    val breakpoint: RavenBreakpoint,
    val columns: Int,
    val margin: Dp,
    val gutter: Dp,
    val videoGridColumns: Int,
    val galleryGridColumns: Int,
)

/**
 * HarmonyOS Design 4-tier responsive breakpoint, grid, height class, and modal sizing system.
 */
object RavenLayout {
    const val BREAKPOINT_SM_DP: Int = 320
    const val BREAKPOINT_MD_DP: Int = 600
    const val BREAKPOINT_LG_DP: Int = 840
    const val BREAKPOINT_DESKTOP_DP: Int = 1200
    const val BREAKPOINT_XL_DP: Int = 1600

    const val HEIGHT_SHORT_MAX_DP: Int = 480
    const val HEIGHT_NORMAL_MAX_DP: Int = 720

    // Button layout tokens
    val ButtonMaxWidth: Dp = 448.dp
    val ButtonRowSpacing: Dp = 12.dp

    // Dialog sizing tokens: width = min(screenWidth - 32dp, 400dp / 480dp XL), max height = 90% viewport
    val DialogMaxWidth: Dp = 400.dp
    val DialogExtraLargeMaxWidth: Dp = 480.dp
    val DialogHorizontalMargin: Dp = 16.dp
    const val DIALOG_MAX_HEIGHT_FRACTION: Float = 0.90f

    // Sheet sizing tokens (phone portrait, landscape, tablet/foldable center panel)
    const val SHEET_MEDIUM_HEIGHT_FRACTION: Float = 0.60f
    val SheetLargeTopClearance: Dp = 8.dp
    val SheetLandscapeMaxWidth: Dp = 480.dp
    val SheetCenterMaxWidth: Dp = 480.dp
    val SheetCenterDefaultHeight: Dp = 560.dp
    val SheetCenterMinHeight: Dp = 320.dp
    const val SHEET_CENTER_MAX_HEIGHT_FRACTION: Float = 0.90f
    const val SHEET_CENTER_MIN_VIEWPORT_HEIGHT_DP: Int = 480

    // Desktop / large-screen content constraint
    val DesktopContentMaxWidth: Dp = 1280.dp

    fun windowClassForWidth(widthDp: Int): RavenWindowClass = when {
        widthDp < BREAKPOINT_MD_DP -> RavenWindowClass.COMPACT
        widthDp < BREAKPOINT_LG_DP -> RavenWindowClass.MEDIUM
        widthDp < BREAKPOINT_DESKTOP_DP -> RavenWindowClass.EXPANDED
        widthDp < BREAKPOINT_XL_DP -> RavenWindowClass.LARGE
        else -> RavenWindowClass.EXTRA_LARGE
    }

    /** Computes dialog width: `min(screenWidthDp - 32dp, 400dp)` (`480dp` on `EXTRA_LARGE`). */
    fun computeDialogWidth(screenWidthDp: Int): Dp {
        val maxWidthDp = if (screenWidthDp >= BREAKPOINT_XL_DP) {
            DialogExtraLargeMaxWidth.value.toInt()
        } else {
            DialogMaxWidth.value.toInt()
        }
        val available = (screenWidthDp - 32).coerceAtLeast(240)
        return available.coerceAtMost(maxWidthDp).dp
    }

    /**
     * Returns true on medium/expanded/large screens (`widthDp >= 600dp` and `heightDp >= 480dp`)
     * where centered sheets are supported without cramping landscape phones.
     */
    fun supportsCenteredSheet(
        widthDp: Int,
        heightDp: Int = Int.MAX_VALUE,
    ): Boolean = widthDp >= BREAKPOINT_MD_DP && heightDp >= SHEET_CENTER_MIN_VIEWPORT_HEIGHT_DP

    fun gridSpecForWidth(widthDp: Int): RavenGridSpec {
        if (widthDp < BREAKPOINT_SM_DP) {
            return RavenGridSpec(
                breakpoint = RavenBreakpoint.XS,
                columns = 2,
                margin = 12.dp,
                gutter = 8.dp,
                videoGridColumns = 1,
                galleryGridColumns = 2,
            )
        }
        val maxCols = resolveMaxGridColumns(widthDp)
        val videoCols = resolveGridColumns(widthDp, VIDEO_MIN_CARD_WIDTH_DP, maxCols)
        val galleryCols = resolveGridColumns(widthDp, MANGA_MIN_CARD_WIDTH_DP, maxCols)
        return when {
            widthDp < BREAKPOINT_MD_DP -> RavenGridSpec(
                breakpoint = RavenBreakpoint.SM,
                columns = 4,
                margin = 16.dp,
                gutter = 12.dp,
                videoGridColumns = videoCols,
                galleryGridColumns = galleryCols,
            )
            widthDp < BREAKPOINT_LG_DP -> RavenGridSpec(
                breakpoint = RavenBreakpoint.MD,
                columns = 8,
                margin = 24.dp,
                gutter = 16.dp,
                videoGridColumns = videoCols,
                galleryGridColumns = galleryCols,
            )
            else -> RavenGridSpec(
                breakpoint = RavenBreakpoint.LG,
                columns = 12,
                margin = 32.dp,
                gutter = 20.dp,
                videoGridColumns = videoCols,
                galleryGridColumns = galleryCols,
            )
        }
    }
}
