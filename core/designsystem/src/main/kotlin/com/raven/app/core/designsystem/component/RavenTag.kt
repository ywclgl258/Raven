package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Pure non-interactive metadata tag pill (`Surface1`, optional `0.5dp` hairline, `InkSecondary`,
 * `heightIn(min = 34.dp)`). Deliberately carries zero clickable, focusable, or role semantics
 * so it remains visually and semantically distinct from [RavenFilterChip].
 */
@Composable
fun RavenTag(
    label: String,
    modifier: Modifier = Modifier,
    showHairline: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val borderModifier = if (showHairline) {
        Modifier.border(0.5.dp, colors.hairline, RavenShapes.PillShape)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.surface1)
            .then(borderModifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
