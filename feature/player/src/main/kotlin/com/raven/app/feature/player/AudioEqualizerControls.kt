package com.raven.app.feature.player

import com.raven.app.core.media.playback.AUDIO_EQUALIZER_MAX_MB
import com.raven.app.core.media.playback.AUDIO_EQUALIZER_MIN_MB
import com.raven.app.core.media.playback.AudioEqualizerPreset
import kotlinx.coroutines.flow.update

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
