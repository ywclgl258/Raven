@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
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
internal fun BlockedTermsScopeSegmentedControl(
    selected: BlockedTermsScope,
    globalCount: Int,
    siteLabel: String,
    siteCount: Int,
    onSelect: (BlockedTermsScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ScopeSegmentButton(
            label = "全局屏蔽 ($globalCount)",
            selected = selected == BlockedTermsScope.GLOBAL,
            onClick = { onSelect(BlockedTermsScope.GLOBAL) },
            modifier = Modifier
                .weight(1f)
                .testTag("blocked_terms_scope_global"),
        )
        ScopeSegmentButton(
            label = "当前站点 · $siteLabel ($siteCount)",
            selected = selected == BlockedTermsScope.CURRENT_SITE,
            onClick = { onSelect(BlockedTermsScope.CURRENT_SITE) },
            modifier = Modifier
                .weight(1f)
                .testTag("blocked_terms_scope_site"),
        )
    }
}

@Composable
internal fun ScopeSegmentButton(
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
    val bg by animateColorAsState(
        targetValue = if (selected) colors.surface3 else colors.surface1,
        animationSpec = colorSpec,
        label = "blockedScopeBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.outlineSubtle else colors.surface1,
        animationSpec = colorSpec,
        label = "blockedScopeBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) colors.inkPrimary else colors.inkSecondary,
        animationSpec = colorSpec,
        label = "blockedScopeText",
    )

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(bg)
            .border(0.5.dp, borderColor, RavenShapes.ControlShape)
            .ravenSpringPress()
            .clickable(role = Role.Tab) {
                if (!selected) {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                }
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
