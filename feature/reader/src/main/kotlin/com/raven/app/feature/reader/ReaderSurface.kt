package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.designsystem.theme.ReaderSurfacePalette

/**
 * Resolves the persisted reader background palette against the live app chrome. OBSIDIAN keeps
 * following the theme; the fixed paper surfaces ignore it. Recomputed only when the palette id or
 * theme colors change, so per-page canvas reads stay cheap during paging.
 */
@Composable
internal fun rememberReaderSurfacePalette(uiState: ReaderUiState): ReaderSurfacePalette {
    val colors = LocalRavenColors.current
    return remember(uiState.preferences.backgroundPalette, colors) {
        ReaderBackgroundPalette.fromId(uiState.preferences.backgroundPalette).resolvePalette(colors)
    }
}
