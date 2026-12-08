package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/** Colour swatch row shared by the long-press sheet and the note editor. */
@Composable
internal fun NovelHighlightColorRow(selectedColor: String, onSelect: (String) -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NOVEL_HIGHLIGHT_OPTIONS.forEach { option ->
            val selected = option.id == selectedColor
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(novelHighlightColor(option.id, colors))
                        .border(if (selected) 2.dp else 0.8.dp, if (selected) colors.crimson else colors.hairline, CircleShape)
                        .semantics { role = Role.RadioButton; this.selected = selected }
                        .clickable { onSelect(option.id) },
                )
                Text(option.label, style = MaterialTheme.typography.labelSmall, color = if (selected) colors.crimson else colors.inkSecondary)
            }
        }
    }
}

/** Compact excerpt preview used in the long-press sheet and the annotation list. */
@Composable
internal fun NovelExcerptLine(text: String, maxLines: Int = 3) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier.fillMaxWidth().clip(RavenShapes.ControlShape)
            .background(colors.surface2).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text.ifBlank { "（空）" },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
