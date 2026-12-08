package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Comic reader canvas surface set. Kept separate from the app chrome so the page viewport can
 * switch to a paper-like reading surface without recoloring toolbars.
 */
@Immutable
data class ReaderSurfacePalette(
    val canvas: Color,
    val surface: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val hairline: Color,
    /** Preview swatch shown in the palette picker. */
    val swatch: Color,
    /** `true` when the canvas is dark enough for the OLED smart-edge background blending. */
    val supportsSmartEdge: Boolean,
)

/**
 * Reader background palettes. Ids match the persisted `reader_preferences.background_palette`
 * values (`OBSIDIAN` / `DARK_GRAY` / `SEPIA` / `PAPER` / `WHITE`).
 */
enum class ReaderBackgroundPalette(
    val id: String,
    val label: String,
    /** `true` when the canvas is dark enough for OLED smart-edge sampling/blending. */
    val supportsSmartEdge: Boolean,
) {
    OBSIDIAN("OBSIDIAN", "黑曜石", supportsSmartEdge = true),
    DARK_GRAY("DARK_GRAY", "深灰", supportsSmartEdge = true),
    SEPIA("SEPIA", "羊皮纸", supportsSmartEdge = false),
    PAPER("PAPER", "纸白", supportsSmartEdge = false),
    WHITE("WHITE", "纯白", supportsSmartEdge = false),
    ;

    /**
     * Resolves the palette against the active app chrome. [OBSIDIAN] follows the live theme so a
     * light app skin keeps its own canvas; the remaining palettes are fixed reading surfaces.
     */
    fun resolvePalette(fallback: RavenExtendedColors): ReaderSurfacePalette = when (this) {
        OBSIDIAN -> ReaderSurfacePalette(
            canvas = fallback.canvas,
            surface = fallback.surface1,
            inkPrimary = fallback.inkPrimary,
            inkSecondary = fallback.inkSecondary,
            hairline = fallback.hairline,
            swatch = fallback.canvas,
            supportsSmartEdge = supportsSmartEdge,
        )
        DARK_GRAY -> ReaderSurfacePalette(
            canvas = Color(0xFF1B1C1F),
            surface = Color(0xFF26272B),
            inkPrimary = Color(0xFFE6E7EA),
            inkSecondary = Color(0xFF9DA0A8),
            hairline = Color(0x1FFFFFFF),
            swatch = Color(0xFF1B1C1F),
            supportsSmartEdge = supportsSmartEdge,
        )
        SEPIA -> ReaderSurfacePalette(
            canvas = Color(0xFFF2E7D0),
            surface = Color(0xFFE7D9BC),
            inkPrimary = Color(0xFF3A2E21),
            inkSecondary = Color(0xFF6B5B47),
            hairline = Color(0x223A2E21),
            swatch = Color(0xFFF2E7D0),
            supportsSmartEdge = supportsSmartEdge,
        )
        PAPER -> ReaderSurfacePalette(
            canvas = Color(0xFFF7F7F9),
            surface = Color(0xFFECECF0),
            inkPrimary = Color(0xFF1A1A1E),
            inkSecondary = Color(0xFF5D5D66),
            hairline = Color(0x1F1A1A1E),
            swatch = Color(0xFFF7F7F9),
            supportsSmartEdge = supportsSmartEdge,
        )
        WHITE -> ReaderSurfacePalette(
            canvas = Color(0xFFFFFFFF),
            surface = Color(0xFFF0F0F3),
            inkPrimary = Color(0xFF141418),
            inkSecondary = Color(0xFF5A5A63),
            hairline = Color(0x1F141418),
            swatch = Color(0xFFFFFFFF),
            supportsSmartEdge = supportsSmartEdge,
        )
    }

    companion object {
        fun fromId(id: String?): ReaderBackgroundPalette =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: OBSIDIAN
    }
}
