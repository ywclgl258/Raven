package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@Composable
internal fun PinnedSiteSection(
    sites: List<SiteDescriptor>,
    columns: Int,
    tiles: SiteTileOptions,
    pinnedExpanded: Boolean,
    onToggle: () -> Unit,
    reorderEnabled: Boolean,
    onReorder: (List<SiteDescriptor>) -> Unit,
    onDragOrderChanged: (List<SiteId>?) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PinnedSiteHeader(sites.size, reorderEnabled, pinnedExpanded, onToggle)
        val motionReduced = LocalMotionReduced.current
        AnimatedVisibility(
            visible = pinnedExpanded,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                expandVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                shrinkVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))
            },
        ) {
            if (sites.isEmpty()) {
                Text(
                    text = "点击下方任意站点即可加入常用置顶",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            } else {
                SiteSwitcherReorderablePinnedGrid(sites, columns, tiles, reorderEnabled, onReorder, onDragOrderChanged)
            }
        }
    }
}

@Composable
private fun PinnedSiteHeader(count: Int, reorderEnabled: Boolean, pinnedExpanded: Boolean, onToggle: () -> Unit) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggle()
            }
            .padding(vertical = 4.dp)
            .testTag("site_switcher_pinned_header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Filled.PushPin,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "常用站点",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                modifier = Modifier.semantics { heading() },
            )
            RavenStatusPill(
                text = count.toString(),
                tone = if (count > 0) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
            )
            if (reorderEnabled && count > 1) {
                Text(
                    text = "长按拖动排序",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    modifier = Modifier.testTag("site_switcher_reorder_hint"),
                )
            }
        }

        val motionReduced = LocalMotionReduced.current
        val chevronRotation = animateFloatAsState(
            targetValue = if (pinnedExpanded) 180f else 0f,
            animationSpec = if (motionReduced) {
                snap()
            } else {
                tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
            },
            label = "siteSwitcherPinnedChevron",
        )
        Icon(
            imageVector = RavenIcons.Outlined.ExpandMore,
            contentDescription = if (pinnedExpanded) "收起常用站点" else "展开常用站点",
            tint = colors.inkSecondary,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = chevronRotation.value },
        )
    }
}
