package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.playback.AudioPlaybackController
import kotlin.math.abs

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

internal fun formatAudioSpeedLabel(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    val num = if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
    return "${num}×"
}
