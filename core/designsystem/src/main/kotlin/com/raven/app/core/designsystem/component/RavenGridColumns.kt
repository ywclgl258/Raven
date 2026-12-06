package com.raven.app.core.designsystem.component

import com.raven.app.core.designsystem.theme.RavenLayout

/** Minimum card width in `dp` for manga / gallery grid cells. */
const val MANGA_MIN_CARD_WIDTH_DP: Int = 180

/** Minimum card width in `dp` for 16:9 video grid cells. */
const val VIDEO_MIN_CARD_WIDTH_DP: Int = 216

/** Horizontal page margin in `dp` applied on both leading and trailing edges of media grids. */
const val GRID_PAGE_MARGIN_DP: Int = 16

/** Inter-item horizontal gutter in `dp` between media grid columns. */
const val GRID_ITEM_SPACING_DP: Int = 12

/** Default maximum grid column count for widths below [RavenLayout.BREAKPOINT_XL_DP]. */
const val GRID_DEFAULT_MAX_COLUMNS: Int = 6

/** Maximum grid column count for extra-large viewports (`>= 1600dp`). */
const val GRID_EXTRA_LARGE_MAX_COLUMNS: Int = 8

/** Resolves the column ceiling for [widthDp]: `8` on `EXTRA_LARGE` (`>= 1600dp`), `6` otherwise. */
fun resolveMaxGridColumns(widthDp: Int): Int =
    if (widthDp >= RavenLayout.BREAKPOINT_XL_DP) {
        GRID_EXTRA_LARGE_MAX_COLUMNS
    } else {
        GRID_DEFAULT_MAX_COLUMNS
    }

/**
 * Single source of truth for responsive media grid column counts:
 * `floor((availableWidthDp - 2 * margin + spacing) / (minCardWidthDp + spacing))`,
 * clamped to `2..maxColumns`.
 */
fun resolveGridColumns(
    availableWidthDp: Int,
    minCardWidthDp: Int,
    maxColumns: Int = GRID_DEFAULT_MAX_COLUMNS,
): Int {
    val safeMinCardWidth = minCardWidthDp.coerceAtLeast(1)
    val usable = availableWidthDp - 2 * GRID_PAGE_MARGIN_DP
    val cols = (usable + GRID_ITEM_SPACING_DP) / (safeMinCardWidth + GRID_ITEM_SPACING_DP)
    return cols.coerceIn(2, maxColumns.coerceAtLeast(2))
}
