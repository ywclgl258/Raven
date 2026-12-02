package com.raven.app.feature.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun DownloadSectionHeader(
    section: DownloadSection,
    onToggle: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggle()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("download_section_${section.key}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = listOfNotNull(
                    "${section.items.size} 项",
                    section.subtitle,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val motionReduced = com.raven.app.core.designsystem.theme.LocalMotionReduced.current
        val chevronRotation = animateFloatAsState(
            targetValue = if (section.isCollapsed) 0f else 180f,
            animationSpec = if (motionReduced) {
                snap()
            } else {
                tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
            },
            label = "dlSectionChevronRotation",
        )
        RavenIconButton(
            onClick = onToggle,
            modifier = Modifier.size(48.dp),
            contentDescription = if (section.isCollapsed) "展开${section.title}" else "收起${section.title}",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation.value },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadLayoutSheet(
    selectedSort: DownloadSort,
    selectedGroupMode: DownloadGroupMode,
    customGroupCount: Int,
    onSelectSort: (DownloadSort) -> Unit,
    onSelectGroupMode: (DownloadGroupMode) -> Unit,
    onManageGroups: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "排列与分组",
        subtitle = "调整下载与收藏的展示方式，不改变实际下载队列",
        modifier = Modifier.testTag("downloads_layout_sheet"),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RavenGroupedSection(title = "排序方式") {
                FlowRow(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DownloadSort.entries.forEach { sort ->
                        RavenFilterChip(
                            label = sort.label,
                            selected = sort == selectedSort,
                            onClick = { onSelectSort(sort) },
                            modifier = Modifier.testTag("download_sort_${sort.name}"),
                        )
                    }
                }
            }
            RavenGroupedSection(
                title = "列表分组",
                footer = "按标签分组时，同一作品会出现在它所属的每个标签分区中。",
            ) {
                FlowRow(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DownloadGroupMode.entries.forEach { mode ->
                        RavenFilterChip(
                            label = mode.label,
                            selected = mode == selectedGroupMode,
                            onClick = { onSelectGroupMode(mode) },
                            modifier = Modifier.testTag("download_group_mode_${mode.name}"),
                        )
                    }
                }
            }
            RavenGroupedSection {
                RavenGroupedRow(
                    title = "管理自定义分组",
                    subtitle = "新建、批量归类、重命名或合并",
                    value = "$customGroupCount 个",
                    icon = RavenIcons.Outlined.Folder,
                    showChevron = true,
                    onClick = onManageGroups,
                    modifier = Modifier.testTag("downloads_manage_groups"),
                )
            }
        }
    }
}
