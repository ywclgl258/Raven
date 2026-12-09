@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.playback.AUDIO_EQUALIZER_BAND_LABELS
import com.raven.app.core.media.playback.AUDIO_EQUALIZER_MAX_MB
import com.raven.app.core.media.playback.AUDIO_EQUALIZER_MIN_MB
import com.raven.app.core.media.playback.AUDIO_EQUALIZER_PRESETS
import com.raven.app.core.media.playback.AudioEqualizerPreset
import kotlinx.coroutines.flow.update

/** 5-band equalizer with presets; low-band gain also drives the bass boost. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioEqualizerSheet(
    enabled: Boolean,
    bands: List<Int>,
    onEnabledChange: (Boolean) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onPreset: (AudioEqualizerPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    var localBands by remember { mutableStateOf(bands) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "均衡器",
        subtitle = "5 段调节，60Hz / 230Hz 增益会同步增强低音",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "启用均衡器",
                    subtitle = "设备不支持时自动降级，不影响播放",
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    icon = RavenIcons.Outlined.GraphicEq,
                )
            }
            AudioEqualizerPresetChips(onPreset = { preset ->
                localBands = preset.bands
                onPreset(preset)
            })
            RavenGroupedSection(title = "频段增益") {
                AUDIO_EQUALIZER_BAND_LABELS.forEachIndexed { index, label ->
                    RavenGroupedSliderRow(
                        title = label,
                        value = localBands.getOrElse(index) { 0 }.toFloat(),
                        onValueChange = { raw ->
                            val millibels = raw.toInt().coerceIn(AUDIO_EQUALIZER_MIN_MB, AUDIO_EQUALIZER_MAX_MB)
                            localBands = localBands.toMutableList().also { it[index] = millibels }
                            onBandChange(index, millibels)
                        },
                        valueLabel = formatEqualizerDb(localBands.getOrElse(index) { 0 }),
                        enabled = enabled,
                        valueRange = AUDIO_EQUALIZER_MIN_MB.toFloat()..AUDIO_EQUALIZER_MAX_MB.toFloat(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioEqualizerPresetChips(onPreset: (AudioEqualizerPreset) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AUDIO_EQUALIZER_PRESETS.forEach { preset ->
            RavenFilterChip(label = preset.name, selected = false, onClick = { onPreset(preset) })
        }
    }
}

private fun formatEqualizerDb(millibels: Int): String {
    val db = millibels / 100f
    val magnitude = if (db % 1f == 0f) db.toInt().toString() else db.toString()
    return "${if (db > 0f) "+" else ""}$magnitude dB"
}

/** Equalizer controls surfaced from the audio page's bottom sheet. */
internal fun AudioWorkViewModel.setEqualizerEnabled(enabled: Boolean) {
    contentState.update { it.copy(audioEqualizerEnabled = enabled) }
    playbackPort.setAudioEqualizerEnabled(enabled)
}

internal fun AudioWorkViewModel.setEqualizerBand(index: Int, millibels: Int) {
    val bands = uiState.value.audioEqualizerBands.toMutableList()
    if (index !in bands.indices) return
    bands[index] = millibels.coerceIn(AUDIO_EQUALIZER_MIN_MB, AUDIO_EQUALIZER_MAX_MB)
    applyEqualizerBands(bands)
}

internal fun AudioWorkViewModel.applyEqualizerPreset(preset: AudioEqualizerPreset) {
    applyEqualizerBands(preset.bands)
    _messages.tryEmit("均衡器预设：${preset.name}")
}

private fun AudioWorkViewModel.applyEqualizerBands(bands: List<Int>) {
    contentState.update { it.copy(audioEqualizerBands = bands) }
    playbackPort.setAudioEqualizerBands(bands)
}
