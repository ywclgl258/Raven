package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.formatSpeedValue
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlin.math.abs
import kotlin.math.roundToInt

/** 音声倍速与快进/快退步长 BottomSheet。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AudioSpeedSheet(
    currentSpeed: Float,
    seekStepSeconds: Int,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectSeekStep: (Int) -> Unit,
) {
    var sliderSpeed by remember(currentSpeed) { mutableFloatStateOf(currentSpeed) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放倍速",
        subtitle = "当前：${formatAudioSpeedLabel(currentSpeed)}",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AudioWorkViewModel.AUDIO_SPEED_PRESETS.forEach { preset ->
                    RavenFilterChip(
                        label = formatAudioSpeedLabel(preset),
                        selected = abs(currentSpeed - preset) < 0.01f,
                        onClick = { onSelectSpeed(preset) },
                    )
                }
            }

            RavenGroupedSection(title = "精细调节") {
                RavenGroupedSliderRow(
                    title = "当前倍速",
                    value = sliderSpeed,
                    onValueChange = { raw ->
                        val snapped = snapFloatToStep(
                            value = raw,
                            step = 0.05f,
                            min = AudioPlaybackController.MIN_SPEED,
                            max = AudioPlaybackController.MAX_SPEED,
                        )
                        sliderSpeed = snapped
                        onSelectSpeed(snapped)
                    },
                    valueLabel = formatAudioSpeedLabel(sliderSpeed),
                    icon = RavenIcons.Outlined.Speed,
                    valueRange = AudioPlaybackController.MIN_SPEED..AudioPlaybackController.MAX_SPEED,
                )
                if (abs(currentSpeed - 1.0f) >= 0.01f) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "恢复原速",
                        value = "1×",
                        icon = RavenIcons.Outlined.RestartAlt,
                        onClick = { onSelectSpeed(1.0f) },
                    )
                }
            }

            RavenGroupedSection(title = "快进 / 快退步长") {
                AudioSeekStepChips(seekStepSeconds, onSelectSeekStep)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioSeekStepChips(
    seekStepSeconds: Int,
    onSelectSeekStep: (Int) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AudioWorkViewModel.AUDIO_SEEK_STEP_PRESETS_SECONDS.forEach { preset ->
            RavenFilterChip(
                label = "${preset} 秒",
                selected = seekStepSeconds == preset,
                onClick = { onSelectSeekStep(preset) },
            )
        }
    }
}

internal fun formatAudioSpeedLabel(speed: Float): String =
    formatSpeedValue(speed, minFractionDigits = 0, maxFractionDigits = 2)

@Composable
private fun AudioSleepTrackOptions(
    sleepTimer: AudioSleepTimerState,
    onDismiss: () -> Unit,
    onSetAfterCurrentTrack: () -> Unit,
    onCancelTimer: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (sleepTimer.isActive) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = if (sleepTimer.stopAfterCurrentTrack) "已开启本轨播完暂停" else "定时倒计时中",
                value = sleepTimer.formattedRemaining,
                icon = RavenIcons.Filled.Bedtime,
                iconTint = colors.crimson,
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "取消睡眠定时",
                destructive = true,
                onClick = {
                    onCancelTimer()
                    onDismiss()
                },
            )
        }
    }

    RavenGroupedSection(title = "按音轨结束") {
        RavenGroupedRow(
            title = "播完当前音轨后暂停",
            subtitle = "避免助眠音频在句中突然截断",
            icon = RavenIcons.Outlined.SkipNext,
            iconTint = if (sleepTimer.stopAfterCurrentTrack) colors.crimson else colors.inkSecondary,
            trailingContent = if (sleepTimer.stopAfterCurrentTrack) {
                {
                    Icon(
                        imageVector = RavenIcons.Outlined.Check,
                        contentDescription = "已选中",
                        tint = colors.crimson,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                null
            },
            onClick = {
                onSetAfterCurrentTrack()
                onDismiss()
            },
        )
    }
}

@Composable
private fun AudioSleepPresets(
    sleepTimer: AudioSleepTimerState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AudioWorkViewModel.AUDIO_SLEEP_TIMER_PRESETS_MINUTES.forEach { preset ->
            RavenFilterChip(
                label = "${preset} 分钟",
                selected = !sleepTimer.stopAfterCurrentTrack &&
                    sleepTimer.isActive &&
                    sleepTimer.durationMinutes == preset,
                onClick = {
                    onSetMinutes(preset)
                    onDismiss()
                },
            )
        }
    }
}

/** 音声睡眠定时 BottomSheet：支持预设分钟、自定义滑块及“播完当前音轨后暂停”。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AudioSleepTimerSheet(
    sleepTimer: AudioSleepTimerState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
    onSetAfterCurrentTrack: () -> Unit,
    onCancelTimer: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var customMinutes by remember(sleepTimer.durationMinutes) {
        mutableIntStateOf(
            sleepTimer.durationMinutes?.takeIf {
                it in AudioPlaybackController.MIN_SLEEP_MINUTES..AudioPlaybackController.MAX_SLEEP_MINUTES
            } ?: 30,
        )
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "睡眠定时",
        subtitle = when {
            sleepTimer.stopAfterCurrentTrack -> "将在当前音轨播放完成后自动暂停"
            sleepTimer.isActive -> "剩余 ${sleepTimer.formattedRemaining} 后自动暂停播放（后台生效）"
            else -> "离开本页继续后台播放时同样生效"
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AudioSleepTrackOptions(sleepTimer, onDismiss, onSetAfterCurrentTrack, onCancelTimer)

            AudioSleepPresets(sleepTimer, onDismiss, onSetMinutes)

            RavenGroupedSection(title = "自定义时长 (1–180 分钟)") {
                RavenGroupedSliderRow(
                    title = "定时暂停",
                    value = customMinutes.toFloat(),
                    onValueChange = { raw ->
                        customMinutes = raw.roundToInt().coerceIn(
                            AudioPlaybackController.MIN_SLEEP_MINUTES,
                            AudioPlaybackController.MAX_SLEEP_MINUTES,
                        )
                    },
                    valueLabel = "${customMinutes} 分钟",
                    icon = RavenIcons.Outlined.Bedtime,
                    valueRange = AudioPlaybackController.MIN_SLEEP_MINUTES.toFloat()..
                        AudioPlaybackController.MAX_SLEEP_MINUTES.toFloat(),
                )
            }

            RavenPrimaryButton(
                text = "开启 ${customMinutes} 分钟定时",
                onClick = {
                    onSetMinutes(customMinutes)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}
