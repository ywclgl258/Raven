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

/** 目录规范化时剥离的纯格式尾段（与站点解析器保持一致），避免 MP3/WAV 版本目录重复出现。 */
private val AUDIO_FORMAT_FOLDER_NAMES = setOf(
    "mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless", "mp3版", "wav版",
)

/**
 * 把音轨目录路径规范化为展示/筛选用的内容目录：
 * `本編/MP3` → `本編`，`SE有` → `SE有`，空串保持 `null`。
 */
internal fun normalizeAudioFolderPath(folderPath: String?): String? {
    val segments = folderPath?.split('/')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    if (segments.isEmpty()) return null
    val content = if (segments.last().lowercase(java.util.Locale.ROOT) in AUDIO_FORMAT_FOLDER_NAMES) {
        segments.dropLast(1)
    } else {
        segments
    }
    return content.joinToString("/").ifBlank { null }
}

/**
 * 解析默认应展示的音轨目录：优先「本編 / 本篇 / 基础音频」等基础内容目录（按优先名、再按
 * 站点目录顺序）；没有基础名时取站点树中的第一个目录。目录不足两个时返回 `null`（展示全部）。
 */
internal fun resolveDefaultAudioFolder(folders: List<String>): String? {
    if (folders.size < 2) return null
    val preferred = folders.withIndex()
        .mapNotNull { (index, folder) ->
            baseFolderPriority(folder).takeIf { it >= 0 }?.let { priority -> Triple(priority, index, folder) }
        }
        .minWithOrNull(compareBy({ it.first }, { it.second }))
    return preferred?.third ?: folders.first()
}

private val BASE_AUDIO_FOLDER_NAMES = listOf(
    "本編", "本篇", "本篇音声", "基础音频", "基礎音聲", "基础音声", "base", "main", "本编",
)

private fun baseFolderPriority(folder: String): Int =
    BASE_AUDIO_FOLDER_NAMES.indexOfFirst { it.equals(folder.trim(), ignoreCase = true) }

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
    val folder = if (splitIndex > 0) {
        normalizeAudioFolderPath(trimmed.substring(0, splitIndex).trim())
    } else {
        null
    }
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
