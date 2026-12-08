package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

/**
 * Inline custom tap-zone editor. Each region row lists "跟随预设" plus the four mapped actions; an
 * absent mapping falls back to the preset, while an explicit 无 swallows taps in that region.
 * Expands in place inside the settings sheet — no nested dialog.
 */
@Composable
internal fun ReaderTapZoneEditor(
    actions: TapZoneActionsMap?,
    onActionsChange: (TapZoneActionsMap?) -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var expanded by remember { mutableStateOf(false) }
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "自定义点击区",
        subtitle = if (actions == null) {
            "按区域指定翻页/菜单动作，未指定区域沿用上方预设"
        } else {
            "已自定义 ${actions.actions.size} 个区域，未指定区域沿用预设"
        },
        icon = RavenIcons.Outlined.TouchApp,
        showChevron = true,
        onClick = { expanded = !expanded },
    )
    AnimatedVisibility(
        visible = expanded,
        enter = RavenMotion.sectionExpandEnter(motionReduced),
        exit = RavenMotion.sectionExpandExit(motionReduced),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                text = "选择“无”会吞掉该区域的轻点、不翻页也不弹出菜单；选择“跟随预设”则恢复预设热区行为。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            TapZoneRegion.entries.forEach { region ->
                ReaderTapZoneRegionRow(
                    region = region,
                    current = actions?.actionFor(region),
                    onSelect = { action -> onActionsChange(actions.withRegion(region, action)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderTapZoneRegionRow(
    region: TapZoneRegion,
    current: TapZoneMappedAction?,
    onSelect: (TapZoneMappedAction?) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = region.label, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenFilterChip(
                label = "跟随预设",
                selected = current == null,
                onClick = { onSelect(null) },
            )
            TapZoneMappedAction.entries.forEach { action ->
                RavenFilterChip(
                    label = action.label,
                    selected = current == action,
                    onClick = { onSelect(action) },
                )
            }
        }
    }
}

/** Returns a new map with [region] set to [action] (`null` removes the mapping). */
internal fun TapZoneActionsMap?.withRegion(
    region: TapZoneRegion,
    action: TapZoneMappedAction?,
): TapZoneActionsMap? {
    val next = (this?.actions ?: emptyMap()).toMutableMap()
    if (action == null) next.remove(region) else next[region] = action
    return if (next.isEmpty()) null else TapZoneActionsMap(next)
}
