package com.raven.app.feature.player

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow

/** 播放列表中的单条音轨展示模型。 */
data class AudioTrackEntry(
    val index: Int,
    val title: String,
    val folder: String?,
    val quality: String,
)

/** 上次听音续播目标（进入详情页仅作展示，用户显式点按播放时才从此位置起播）。 */
data class AudioResumeTarget(
    val trackIndex: Int,
    val positionMs: Long,
)

internal fun parseAudioTrackEntry(
    index: Int,
    rawLabel: String,
    quality: String,
): AudioTrackEntry {
    val trimmed = rawLabel.trim()
    val separator = " · "
    val splitIndex = trimmed.lastIndexOf(separator)
    val folder = if (splitIndex > 0) trimmed.substring(0, splitIndex).trim().ifBlank { null } else null
    val title = if (splitIndex > 0) {
        trimmed.substring(splitIndex + separator.length).trim()
    } else {
        trimmed
    }.ifBlank { "音轨 ${index + 1}" }
    return AudioTrackEntry(
        index = index,
        title = title,
        folder = folder,
        quality = quality.trim().uppercase(),
    )
}

/** Narrow playback port enabling pure-JVM unit tests of [AudioWorkViewModel]. */
internal interface AudioWorkPlaybackPort {
    val state: StateFlow<AudioPlaybackState?>
    val repeatMode: StateFlow<AudioRepeatMode>
    val shuffleMode: StateFlow<Boolean>
    val sleepTimer: StateFlow<AudioSleepTimerState>
    fun play(request: AudioWorkPlayback)
    fun resume()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun seekToTrack(index: Int)
    fun seekToNextTrack()
    fun seekToPreviousTrack()
    fun setSpeed(speed: Float)
    fun setRepeatMode(mode: AudioRepeatMode)
    fun setShuffleMode(enabled: Boolean)
    fun setSeekStepSeconds(seconds: Int)
    fun setAudioEqualizerEnabled(enabled: Boolean)
    fun setAudioEqualizerBands(bands: List<Int>)
    fun setSleepTimerMinutes(minutes: Int): Boolean
    fun setSleepAfterCurrentTrack()
    fun cancelSleepTimer()
    fun clearError()
    fun stop()
}

internal class ControllerAudioWorkPlaybackPort(
    private val controller: AudioPlaybackController,
) : AudioWorkPlaybackPort {
    override val state: StateFlow<AudioPlaybackState?> get() = controller.state
    override val repeatMode: StateFlow<AudioRepeatMode> get() = controller.repeatMode
    override val shuffleMode: StateFlow<Boolean> get() = controller.shuffleMode
    override val sleepTimer: StateFlow<AudioSleepTimerState> get() = controller.sleepTimer
    override fun play(request: AudioWorkPlayback) = controller.play(request)
    override fun resume() = controller.resume()
    override fun pause() = controller.pause()
    override fun togglePlayPause() = controller.togglePlayPause()
    override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    override fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)
    override fun seekToTrack(index: Int) = controller.seekToTrack(index)
    override fun seekToNextTrack() = controller.seekToNextTrack()
    override fun seekToPreviousTrack() = controller.seekToPreviousTrack()
    override fun setSpeed(speed: Float) = controller.setSpeed(speed)
    override fun setRepeatMode(mode: AudioRepeatMode) = controller.setRepeatMode(mode)
    override fun setShuffleMode(enabled: Boolean) = controller.setShuffleMode(enabled)
    override fun setSeekStepSeconds(seconds: Int) = controller.setSeekStepSeconds(seconds)
    override fun setAudioEqualizerEnabled(enabled: Boolean) = controller.setAudioEqualizerEnabled(enabled)
    override fun setAudioEqualizerBands(bands: List<Int>) = controller.setAudioEqualizerBands(bands)
    override fun setSleepTimerMinutes(minutes: Int): Boolean = controller.setSleepTimerMinutes(minutes)
    override fun setSleepAfterCurrentTrack() = controller.setSleepAfterCurrentTrack()
    override fun cancelSleepTimer() = controller.cancelSleepTimer()
    override fun clearError() = controller.clearError()
    override fun stop() = controller.stop()
}

internal data class AudioRuntimeSlice(
    val playback: AudioPlaybackState? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val shuffleMode: Boolean = false,
    val sleepTimer: AudioSleepTimerState = AudioSleepTimerState(),
)

internal class AudioWorkPlaylist(
    val streams: List<VideoStream> = emptyList(),
    val labels: List<String> = emptyList(),
) {
    val tracks: List<AudioTrackEntry> = if (streams.isNotEmpty()) {
        streams.mapIndexed { index, stream -> parseAudioTrackEntry(index, stream.label, stream.quality) }
    } else if (labels.isNotEmpty()) {
        labels.mapIndexed { index, label -> parseAudioTrackEntry(index, label, quality = "") }
    } else {
        emptyList()
    }
    val folders: List<String> = if (tracks.isEmpty()) emptyList() else tracks.mapNotNullTo(linkedSetOf()) { it.folder }.toList()
}

internal data class AudioPersonalSlice(
    val isFavorite: Boolean,
    val shelves: List<ShelfWithSummary>,
    val containingShelfIds: Set<String>,
)
