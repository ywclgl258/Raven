package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderTapZoneChoices(
    onSelectTapZonePreset: (TapZonePreset) -> Unit,
    onTapZonesEnabledChange: (Boolean) -> Unit,
    tapZoneConfig: TapZoneConfig,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.TouchApp,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "点按翻页区域预设",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TapZonePreset.entries.forEach { preset ->
                RavenFilterChip(
                    label = preset.label,
                    selected = tapZoneConfig.preset == preset,
                    onClick = {
                        onSelectTapZonePreset(preset)
                        onTapZonesEnabledChange(preset != TapZonePreset.OFF)
                    },
                )
            }
        }
        Text(
            text = tapZoneConfig.preset.description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
    }
}

@Composable
internal fun ReaderInteractionSettings(
    uiState: ReaderUiState,
    onSelectTapZonePreset: (TapZonePreset) -> Unit,
    onTapZonesReversedChange: (Boolean) -> Unit,
    onMemoryBudgetMbChange: (Int) -> Unit,
    onTapZonesEnabledChange: (Boolean) -> Unit,
    onTapZoneActionsChange: (TapZoneActionsMap?) -> Unit = {},
) {
    val tapZoneConfig = uiState.tapZoneConfig
    RavenGroupedSection(title = "操控与内存") {
        ReaderTapZoneChoices(onSelectTapZonePreset, onTapZonesEnabledChange, tapZoneConfig)
        if (tapZoneConfig.preset != TapZonePreset.OFF) {
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "反转点按翻页方向",
                subtitle = "对调上一页与下一页热区，适配左手握持或个人习惯",
                checked = tapZoneConfig.reversed,
                onCheckedChange = onTapZonesReversedChange,
            )
            ReaderTapZoneEditor(actions = uiState.tapZoneActions, onActionsChange = onTapZoneActionsChange)
        }
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "离屏缓存内存预算（全局）",
            subtitle = "当前设备建议 ${uiState.recommendedMemoryBudgetMb} MiB（范围 32–96 MiB）",
            icon = RavenIcons.Outlined.Memory,
            value = uiState.offscreenMemoryBudgetMb
                .coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)
                .toFloat(),
            onValueChange = { onMemoryBudgetMbChange((it / 8f).roundToInt() * 8) },
            valueLabel = "${uiState.offscreenMemoryBudgetMb} MiB",
            valueRange = READER_MEMORY_BUDGET_MIN_MB.toFloat()..READER_MEMORY_BUDGET_MAX_MB.toFloat(),
            steps = 7,
        )
    }
}
