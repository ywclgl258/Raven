@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import androidx.media3.common.C
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.SettingsDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Five user-facing EQ bands shared by the settings sheet and the audio effects bridge. */
const val AUDIO_EQUALIZER_BAND_COUNT: Int = 5
val AUDIO_EQUALIZER_BAND_LABELS: List<String> = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
private val AUDIO_EQUALIZER_FREQUENCIES_HZ: List<Int> = listOf(60, 230, 910, 3600, 14_000)
const val AUDIO_EQUALIZER_MIN_MB: Int = -1_200
const val AUDIO_EQUALIZER_MAX_MB: Int = 1_200

/** A named preset as five band gains in millibels (100 mB ≈ 1 dB). */
data class AudioEqualizerPreset(val name: String, val bands: List<Int>)

val AUDIO_EQUALIZER_PRESETS: List<AudioEqualizerPreset> = listOf(
    AudioEqualizerPreset("平直", listOf(0, 0, 0, 0, 0)),
    AudioEqualizerPreset("低音增强", listOf(900, 600, 0, -150, -200)),
    AudioEqualizerPreset("人声", listOf(-250, 150, 750, 450, 0)),
    AudioEqualizerPreset("高音", listOf(-200, -100, 0, 500, 850)),
)

fun decodeAudioEqualizerBands(raw: String, bandCount: Int = AUDIO_EQUALIZER_BAND_COUNT): List<Int> {
    val parsed = raw.trim().removeSurrounding("[", "]")
        .split(',')
        .mapNotNull { it.trim().toIntOrNull() }
    if (parsed.size != bandCount) return List(bandCount) { 0 }
    return parsed.map { it.coerceIn(AUDIO_EQUALIZER_MIN_MB, AUDIO_EQUALIZER_MAX_MB) }
}

fun encodeAudioEqualizerBands(bands: List<Int>): String =
    bands.take(AUDIO_EQUALIZER_BAND_COUNT).joinToString(separator = ",", prefix = "[", postfix = "]")

/**
 * Bridges [AppSettings] equalizer state onto the ExoPlayer audio session. Every platform call is
 * guarded: unsupported devices degrade to a no-op instead of crashing playback.
 */
internal class AudioEqualizer(
    private val scope: CoroutineScope,
    private val settings: SettingsDataStore,
) {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var sessionId = C.AUDIO_SESSION_ID_UNSET
    private var enabled = false
    private var bands: List<Int> = List(AUDIO_EQUALIZER_BAND_COUNT) { 0 }
    private var persistBandsJob: Job? = null

    init {
        scope.launch {
            val persisted = settings.readPersistedSettings()
            enabled = persisted.audioEqualizerEnabled
            bands = decodeAudioEqualizerBands(persisted.audioEqualizerBands)
            applyAll()
        }
    }

    fun attachTo(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == sessionId) return
        releaseEffects()
        sessionId = audioSessionId
        equalizer = runCatching { Equalizer(0, audioSessionId).also(::applyBands) }
            .onFailure { RavenLog.w("AudioEqualizer", "Equalizer unsupported, falling back", it) }
            .getOrNull()
        bassBoost = runCatching { BassBoost(0, audioSessionId) }
            .onFailure { RavenLog.w("AudioEqualizer", "Bass boost unsupported, falling back", it) }
            .getOrNull()
        applyAll()
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        applyAll()
        scope.launch { settings.playback.setAudioEqualizerEnabled(value) }
    }

    fun setBands(values: List<Int>) {
        bands = values.take(AUDIO_EQUALIZER_BAND_COUNT).map {
            it.coerceIn(AUDIO_EQUALIZER_MIN_MB, AUDIO_EQUALIZER_MAX_MB)
        }.let { if (it.size == AUDIO_EQUALIZER_BAND_COUNT) it else List(AUDIO_EQUALIZER_BAND_COUNT) { 0 } }
        applyBands()
        persistBandsJob?.cancel()
        persistBandsJob = scope.launch {
            delay(BANDS_PERSIST_DEBOUNCE_MS)
            settings.playback.setAudioEqualizerBands(encodeAudioEqualizerBands(bands))
        }
    }

    fun release() {
        releaseEffects()
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun applyAll() {
        equalizer?.let { effect ->
            effect.enabled = enabled
            if (enabled) applyBands(effect)
        }
        val boost = bassBoost ?: return
        val lowGain = (bands[0] + bands[1]) / 2
        @Suppress("DEPRECATION")
        boost.setStrength(
            (lowGain.coerceAtLeast(0) * 1000 / AUDIO_EQUALIZER_MAX_MB)
                .coerceIn(0, 1000)
                .toShort(),
        )
        boost.enabled = enabled
    }

    private fun applyBands() {
        equalizer?.let(::applyBands)
    }

    private fun applyBands(effect: Equalizer) {
        val range = effect.bandLevelRange
        val deviceBands = effect.numberOfBands.toInt()
        for (index in 0 until AUDIO_EQUALIZER_BAND_COUNT) {
            val target = nearestDeviceBand(effect, deviceBands, AUDIO_EQUALIZER_FREQUENCIES_HZ[index])
            val level = bands[index].coerceIn(range[0].toInt(), range[1].toInt()).toShort()
            runCatching { effect.setBandLevel(target, level) }
                .onFailure { RavenLog.w("AudioEqualizer", "Could not set band level", it) }
        }
    }

    private fun nearestDeviceBand(effect: Equalizer, deviceBands: Int, frequencyHz: Int): Short {
        var best = 0
        var bestDistance = Int.MAX_VALUE
        for (band in 0 until deviceBands) {
            val centerHz = (effect.getCenterFreq(band.toShort()) / 1_000).let { kotlin.math.abs(it - frequencyHz) }
            if (centerHz < bestDistance) {
                bestDistance = centerHz
                best = band
            }
        }
        return best.toShort()
    }

    private fun releaseEffects() {
        equalizer?.let { runCatching { it.enabled = false; it.release() }.onFailure { err -> RavenLog.w("AudioEqualizer", "release failed", err) } }
        bassBoost?.let { runCatching { it.enabled = false; it.release() }.onFailure { err -> RavenLog.w("AudioEqualizer", "release failed", err) } }
        equalizer = null
        bassBoost = null
    }

    private companion object {
        const val BANDS_PERSIST_DEBOUNCE_MS = 400L
    }
}
