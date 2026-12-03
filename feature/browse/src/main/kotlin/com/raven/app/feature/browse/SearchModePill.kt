package com.raven.app.feature.browse

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun SearchModeTogglePill(
    mode: SearchMode,
    onSelectMode: (SearchMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .clip(RavenShapes.PillShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .padding(3.dp)
            .selectableGroup()
            .testTag("search_mode_toggle_pill"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModeSegment(
            label = stringResource(R.string.browse_search_mode_single),
            selected = mode == SearchMode.SINGLE_SITE,
            onClick = { onSelectMode(SearchMode.SINGLE_SITE) },
            modifier = Modifier
                .weight(1f)
                .testTag("search_mode_single"),
        )
        ModeSegment(
            label = stringResource(R.string.browse_search_mode_cross),
            selected = mode == SearchMode.CROSS_SITE,
            onClick = { onSelectMode(SearchMode.CROSS_SITE) },
            modifier = Modifier
                .weight(1f)
                .testTag("search_mode_cross"),
        )
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val colorSpec = if (motionReduced) {
        snap<androidx.compose.ui.graphics.Color>()
    } else {
        tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val container by animateColorAsState(
        targetValue = if (selected) colors.primaryCtaContainer else colors.surface1,
        animationSpec = colorSpec,
        label = "searchModeSegmentContainer",
    )
    val ink by animateColorAsState(
        targetValue = if (selected) colors.primaryCtaInk else colors.inkSecondary,
        animationSpec = colorSpec,
        label = "searchModeSegmentInk",
    )
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RavenShapes.PillShape)
            .background(container)
            .ravenSpringPress()
            .selectable(selected = selected, role = Role.Tab) {
                if (!selected) {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                }
                onClick()
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
