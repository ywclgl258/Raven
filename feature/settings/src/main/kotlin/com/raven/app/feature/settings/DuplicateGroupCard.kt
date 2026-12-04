@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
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
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.storage.DuplicateCopy
import com.raven.app.core.media.storage.DuplicateGroup
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.SiteId
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import androidx.compose.runtime.State

@Composable
internal fun DuplicateGroupHeader(
    colors: RavenExtendedColors,
    group: DuplicateGroup,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    primaryTitle: String,
    shortHash: String,
    chevronRotation: State<Float>,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = if (expanded) "收起副本列表" else "展开副本列表",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggleExpanded()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = primaryTitle,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenStatusPill(
                    text = "${group.copies.size} 份完全一致",
                    tone = RavenStatusTone.WARNING,
                )
                RavenStatusPill(
                    text = "可释放 ${RavenFormatters.formatByteSize(group.reclaimableBytes)}",
                    tone = RavenStatusTone.ACCENT,
                )
            }
            Text(
                text = "SHA-256: $shortHash…",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkTertiary,
            )
        }

        Icon(
            imageVector = RavenIcons.Outlined.ExpandMore,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.graphicsLayer { rotationZ = chevronRotation.value },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DuplicateGroupCard(
    group: DuplicateGroup,
    expanded: Boolean,
    deletingIdentityKey: Triple<DuplicateSource, String, String>?,
    siteLabelProvider: (SiteId) -> String,
    onToggleExpanded: () -> Unit,
    onDeleteCopy: (DuplicateCopy) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val primaryTitle = group.copies.firstOrNull()?.title ?: "重复图集"
    val shortHash = group.fingerprint.take(12)
    val chevronRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
        },
        label = "dupGroupChevronRotation",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .testTag("duplicate_group_$shortHash"),
    ) {
        DuplicateGroupHeader(colors, group, expanded, onToggleExpanded, primaryTitle, shortHash, chevronRotation)

        AnimatedVisibility(
            visible = expanded,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                expandVertically(
                    tween(RavenMotion.TAB_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
                ) + fadeIn(
                    tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
                )
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                shrinkVertically(
                    tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
                ) + fadeOut(
                    tween(RavenMotion.MICRO_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
                )
            },
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                group.copies.forEach { copy ->
                    DuplicateCopyRow(colors, siteLabelProvider, deletingIdentityKey, onDeleteCopy, copy)
                }
            }
        }
    }
}

internal fun LazyListScope.duplicateGroups(
    uiState: DuplicateScannerUiState,
    siteLabelProvider: (SiteId) -> String,
    onToggleGroup: (String) -> Unit,
    onRequestDeleteCopy: (DuplicateGroup, DuplicateCopy) -> Unit,
) {
    items(
        items = uiState.groups,
        key = { it.fingerprint },
    ) { group ->
        val expanded = group.fingerprint in uiState.expandedFingerprints
        DuplicateGroupCard(
            group = group,
            expanded = expanded,
            deletingIdentityKey = uiState.deletingIdentityKey,
            siteLabelProvider = siteLabelProvider,
            onToggleExpanded = { onToggleGroup(group.fingerprint) },
            onDeleteCopy = { copy -> onRequestDeleteCopy(group, copy) },
            modifier = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(placementSpec = null),
        )
    }
}
