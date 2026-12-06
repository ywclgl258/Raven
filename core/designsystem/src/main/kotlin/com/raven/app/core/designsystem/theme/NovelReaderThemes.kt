package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class NovelReaderPalette(
    val canvas: Color,
    val surface: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val hairline: Color,
    val swatch: Color,
)

enum class NovelReaderTheme(
    val id: String,
    val label: String,
) {
    OBSIDIAN("OBSIDIAN", "暗夜黑"),
    DARK_SLATE("DARK_SLATE", "墨灰"),
    SEPIA("SEPIA", "羊皮纸"),
    SAGE("SAGE", "护眼绿"),
    PAPER("PAPER", "纸白"),
    ;

    fun resolvePalette(fallback: RavenExtendedColors): NovelReaderPalette = when (this) {
        OBSIDIAN -> NovelReaderPalette(
            canvas = fallback.canvas,
            surface = fallback.surface1,
            inkPrimary = fallback.inkPrimary,
            inkSecondary = fallback.inkSecondary,
            hairline = fallback.hairline,
            swatch = fallback.canvas,
        )
        DARK_SLATE -> NovelReaderPalette(
            canvas = Color(0xFF1A1C20),
            surface = Color(0xFF23262C),
            inkPrimary = Color(0xFFE6E8EC),
            inkSecondary = Color(0xFFA0A5B1),
            hairline = Color(0x1EFFFFFF),
            swatch = Color(0xFF23262C),
        )
        SEPIA -> NovelReaderPalette(
            canvas = Color(0xFFF3E9D2),
            surface = Color(0xFFE8DBC0),
            inkPrimary = Color(0xFF3A2E21),
            inkSecondary = Color(0xFF6B5B47),
            hairline = Color(0x223A2E21),
            swatch = Color(0xFFF3E9D2),
        )
        SAGE -> NovelReaderPalette(
            canvas = Color(0xFFDCE7DC),
            surface = Color(0xFFCFE0CF),
            inkPrimary = Color(0xFF1F2E22),
            inkSecondary = Color(0xFF4B6150),
            hairline = Color(0x221F2E22),
            swatch = Color(0xFFDCE7DC),
        )
        PAPER -> NovelReaderPalette(
            canvas = Color(0xFFF9F9FB),
            surface = Color(0xFFEEEEF2),
            inkPrimary = Color(0xFF1A1A1E),
            inkSecondary = Color(0xFF5D5D66),
            hairline = Color(0x1F1A1A1E),
            swatch = Color(0xFFF9F9FB),
        )
    }

    companion object {
        fun fromId(id: String?): NovelReaderTheme =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OBSIDIAN
    }
}
