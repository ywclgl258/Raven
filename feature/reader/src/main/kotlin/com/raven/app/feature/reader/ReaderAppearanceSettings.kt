package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences

/** Background palette swatches + page-turn animation picker for the reader settings sheet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderAppearanceSettings(
    prefs: ReaderPreferences,
    onSelectPalette: (ReaderBackgroundPalette) -> Unit,
    onSelectAnimation: (ReaderPageAnimation) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "阅读背景与翻页") {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "背景色板", style = MaterialTheme.typography.bodyLarge, color = colors.inkPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val selected = ReaderBackgroundPalette.fromId(prefs.backgroundPalette)
                ReaderBackgroundPalette.entries.forEach { palette ->
                    ReaderPaletteChip(palette, selected == palette) { onSelectPalette(palette) }
                }
            }
        }
        if (prefs.mode != ReaderMode.STRIP) {
            RavenGroupedDivider(insetWithIcon = true)
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "翻页动画", style = MaterialTheme.typography.bodyLarge, color = colors.inkPrimary)
                ReaderPreferenceChoices(
                    ReaderPageAnimation.entries, ReaderPageAnimation.fromId(prefs.pageAnimation),
                    ReaderPageAnimation::label, onSelectAnimation,
                )
            }
        }
    }
}

@Composable
private fun ReaderPaletteChip(
    palette: ReaderBackgroundPalette,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val swatch = palette.resolvePalette(colors).swatch
    Row(
        modifier = Modifier
            .ravenCardSurface()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .then(if (selected) Modifier.border(1.5.dp, colors.crimson, RavenShapes.PillShape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .size(16.dp)
                .background(swatch, CircleShape)
                .border(1.dp, colors.hairline, CircleShape),
        ) {}
        Text(
            text = palette.label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.crimsonText else colors.inkPrimary,
        )
    }
}
