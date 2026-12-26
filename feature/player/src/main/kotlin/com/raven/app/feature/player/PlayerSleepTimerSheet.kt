package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

@Composable
internal fun PlayerSleepTimerStatus(
    uiState: PlayerUiState,
    onCancelTimer: () -> Unit,
    sleepTimer: PlayerSleepTimerState = uiState.sleepTimer,
) {
    val colors = LocalRavenColors.current
    if (sleepTimer.isActive) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "定时运行中",
                value = sleepTimer.formattedRemaining,
                icon = RavenIcons.Filled.Bedtime,
                iconTint = colors.crimson,
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "取消睡眠定时",
                destructive = true,
                onClick = onCancelTimer,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSleepTimerSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
    onCancelTimer: () -> Unit,
) {
    val sleepTimerFlow = LocalPlayerSleepTimerState.current
    val sleepTimer = if (sleepTimerFlow != null) {
        sleepTimerFlow.collectAsStateWithLifecycle().value
    } else {
        uiState.sleepTimer
    }
    val colors = LocalRavenColors.current
    var customMinutes by remember {
        mutableIntStateOf(
            sleepTimer.durationMinutes.takeIf { it in 1..180 } ?: 20,
        )
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "睡眠定时",
        subtitle = if (sleepTimer.isActive) {
            "剩余 ${sleepTimer.formattedRemaining} 后自动暂停播放"
        } else {
            "支持预设或自定义 1–180 分钟"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SLEEP_TIMER_SHEET),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            PlayerSleepTimerStatus(uiState, onCancelTimer, sleepTimer = sleepTimer)

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerViewModel.SLEEP_TIMER_PRESETS_MINUTES.forEach { preset ->
                    RavenFilterChip(
                        label = "${preset} 分钟",
                        selected = sleepTimer.isActive && sleepTimer.durationMinutes == preset,
                        onClick = { onSetMinutes(preset) },
                    )
                }
            }

            RavenGroupedSection(title = "自定义时长 (1–180 分钟)") {
                RavenGroupedSliderRow(
                    title = "定时暂停",
                    value = customMinutes.toFloat(),
                    onValueChange = { raw ->
                        customMinutes = raw.roundToInt().coerceIn(
                            PlayerViewModel.MIN_SLEEP_MINUTES,
                            PlayerViewModel.MAX_SLEEP_MINUTES,
                        )
                    },
                    valueLabel = "${customMinutes} 分钟",
                    icon = RavenIcons.Outlined.Bedtime,
                    valueRange = PlayerViewModel.MIN_SLEEP_MINUTES.toFloat()..PlayerViewModel.MAX_SLEEP_MINUTES.toFloat(),
                )
            }

            RavenPrimaryButton(
                text = "开启 ${customMinutes} 分钟定时",
                onClick = { onSetMinutes(customMinutes) },
                modifier = Modifier.fillMaxWidth(),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}
