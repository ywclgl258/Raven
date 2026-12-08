package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun LazyItemScope.ShelfListRow(
    shelf: RavenShelfOption,
    onToggleShelf: (shelfId: String, add: Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val rowBg by animateColorAsState(
        targetValue = if (shelf.selected) colors.crimson.copy(alpha = 0.12f) else colors.surface1,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "shelfRowBg",
    )
    val rowBorder by animateColorAsState(
        targetValue = if (shelf.selected) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "shelfRowBorder",
    )
    Row(
        modifier = Modifier
            .animateItem()
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RavenShapes.ControlShape)
            .background(rowBg)
            .border(
                width = 0.5.dp,
                color = rowBorder,
                shape = RavenShapes.ControlShape,
            )
            .toggleable(
                value = shelf.selected,
                role = Role.Checkbox,
                onValueChange = { nextSelected ->
                    feedback.perform(
                        if (nextSelected) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onToggleShelf(shelf.id, nextSelected)
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShelfRowLabel(shelf = shelf)
    }
}

@Composable
private fun RowScope.ShelfRowLabel(shelf: RavenShelfOption) {
    val colors = LocalRavenColors.current
    RavenCheckbox(
        checked = shelf.selected,
        onCheckedChange = null,
    )
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = shelf.name,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (shelf.selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${shelf.itemCount} 项",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkSecondary,
            maxLines = 1,
        )
    }
}
