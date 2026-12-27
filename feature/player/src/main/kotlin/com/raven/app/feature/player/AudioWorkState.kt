package com.raven.app.feature.player

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.playback.AudioEqualizerPreset
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.media.playback.cancelSleepTimer
import com.raven.app.core.media.playback.clearError
import com.raven.app.core.media.playback.seekToNextTrack
import com.raven.app.core.media.playback.seekToPreviousTrack
import com.raven.app.core.media.playback.setAudioEqualizerBands
import com.raven.app.core.media.playback.setAudioEqualizerEnabled
import com.raven.app.core.media.playback.setRepeatMode
import com.raven.app.core.media.playback.setSeekStepSeconds
import com.raven.app.core.media.playback.setShuffleMode
import com.raven.app.core.media.playback.setSleepAfterCurrentTrack
import com.raven.app.core.media.playback.setSleepTimerMinutes
import com.raven.app.core.media.playback.setSpeed
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WorkLayout
import kotlinx.coroutines.flow.StateFlow

/** 音声作品详情页的静态内容 + 个人库状态 + 实时播放状态合并快照。 */
data class AudioWorkUiState(
    val route: RavenRoute.AudioWork,
    val isLoading: Boolean = true,
    val offlineCopyDeleted: Boolean = false,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val playback: AudioPlaybackState? = null,
    val savedResume: AudioResumeTarget? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val shuffleMode: Boolean = false,
    val sleepTimer: AudioSleepTimerState = AudioSleepTimerState(),
    val preferredSpeed: Float = 1.0f,
    val audioSeekStepSeconds: Int = 15,
    val audioEqualizerEnabled: Boolean = false,
    val audioEqualizerBands: List<Int> = List(5) { 0 },
    val autoContinueQueue: Boolean = false,
    val isFavorite: Boolean = false,
    val completedDownload: DownloadItem? = null,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val tracks: List<AudioTrackEntry> = emptyList(),
    val trackFolders: List<String> = emptyList(),
    val playbackStreams: List<VideoStream> = emptyList(),
    val lyricsOpen: Boolean = false,
    val editedStreams: List<VideoStream>? = null,
    val editedTrackLabels: List<String>? = null,
    val workLayout: WorkLayout = WorkLayout.Default,
) {
    val siteId: SiteId get() = SiteId.of(route.siteId)
    val placeholderItem: MediaItem?
        get() = if (route.title.isBlank() && route.coverUrl.isBlank()) {
            null
        } else {
            MediaItem(
                siteId = siteId,
                id = route.mediaId,
                url = route.url,
                kind = MediaKind.AUDIO,
                title = route.title,
                coverUrl = route.coverUrl,
            )
        }
    val compositeKey: String get() = "${route.siteId}:${route.mediaId}"
    val resolvedMediaId: String get() = detail?.item?.id?.takeIf { it.isNotBlank() } ?: route.mediaId
    val resolvedCompositeKey: String get() = detail?.item?.compositeKey ?: compositeKey

    /** 当前正在加载/展示的作品是否就是播放器会话里的那一部（决定按钮形态：播放 vs 接管播放）。 */
    val isLoadedWorkActive: Boolean
        get() = matchesPlayback(playback)

    internal val canControlPlayback: Boolean
        get() = isLoadedWorkActive || tracks.isNotEmpty()

    internal fun usesDownloadedAudio(active: AudioPlaybackState?): Boolean =
        active?.isOffline == true && matchesPlayback(active)

    internal fun matchesPlayback(active: AudioPlaybackState?): Boolean {
        if (active == null) return false
        val item = detail?.item
        return (active.siteId.value == route.siteId && active.mediaId == route.mediaId) ||
            (item != null && active.siteId == item.siteId && active.mediaId == item.id)
    }

    /** 后台是否正在播放另一部音声（进入本详情页不打断它，直到用户主动点击播放或选轨）。 */
    val hasOtherActiveAudio: Boolean
        get() = playback != null && !isLoadedWorkActive

    /** 当前有效倍速：已起播取实时播放器倍速，未起播展示用户预选倍速。 */
    val effectiveSpeed: Float
        get() = if (isLoadedWorkActive) playback?.speed ?: preferredSpeed else preferredSpeed

    /** 当前活跃音轨下标；本作品未处于播放会话时为 `-1`。 */
    val activeTrackIndex: Int
        get() = if (isLoadedWorkActive) playback?.currentTrackIndex ?: 0 else -1

    /** 底部控制面板展示的目标音轨下标：活跃时取当前轨，待播时优先上次续播轨，否则第 0 轨。 */
    val previewTrackIndex: Int
        get() {
            val maxIndex = (tracks.size - 1).coerceAtLeast(0)
            return when {
                isLoadedWorkActive -> activeTrackIndex.coerceIn(0, maxIndex)
                savedResume != null -> savedResume.trackIndex.coerceIn(0, maxIndex)
                else -> 0
            }
        }
}

/** 播放列表中的单条音轨展示模型。 */
data class AudioTrackEntry(
    val index: Int,
    val title: String,
    val folder: String?,
    val quality: String,
)

/** 当前目录下的可见音轨；[selectedFolder] 为 `null` 时返回全部。 */
internal fun filterAudioTracks(
    tracks: List<AudioTrackEntry>,
    selectedFolder: String?,
): List<AudioTrackEntry> = if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }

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

data class AudioProgressSnapshot(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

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

/**
 * Action bundle for the audio-work cluster, built at [AudioWorkScreen] so the viewport/body/sheet
 * composables never receive [AudioWorkViewModel] directly.
 */
internal class AudioWorkTransportActions(
    val advanceQueue: ((MediaItem, String) -> Unit) -> Unit,
    val playPrimaryAction: () -> Unit,
    val restartFromBeginning: () -> Unit,
    val selectTrack: (Int) -> Unit,
    val reload: () -> Unit,
    val seekTo: (Long) -> Unit,
    val seekBy: (Long) -> Unit,
    val skipToPreviousTrack: () -> Unit,
    val skipToNextTrack: () -> Unit,
    val cycleRepeatMode: () -> Unit,
    val toggleShuffle: () -> Unit,
    val openLyrics: () -> Unit,
)

internal class AudioWorkPlaybackActions(
    val retryPlayback: () -> Unit,
    val stopPlayback: () -> Unit,
    val setSleepTimerMinutes: (Int) -> Unit,
    val setSleepAfterCurrentTrack: () -> Unit,
    val cancelSleepTimer: () -> Unit,
    val setSpeed: (Float) -> Unit,
    val setSeekStepSeconds: (Int) -> Unit,
)

internal class AudioWorkQueueActions(
    val movePlaybackTrack: (Int, Int) -> Unit,
    val removePlaybackTrack: (Int) -> Unit,
    val moveQueueItem: (Int, Int) -> Unit,
    val removeQueueItem: (Int) -> Unit,
)

internal class AudioWorkLibraryActions(
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
    val toggleFavorite: () -> Unit,
    val downloadToLibrary: () -> Unit,
    val deleteDownload: (DownloadItem) -> Unit,
)

internal class AudioWorkEqualizerActions(
    val setEqualizerEnabled: (Boolean) -> Unit,
    val setEqualizerBand: (Int, Int) -> Unit,
    val applyEqualizerPreset: (AudioEqualizerPreset) -> Unit,
)

internal class AudioWorkActions(
    val transport: AudioWorkTransportActions,
    val playback: AudioWorkPlaybackActions,
    val queue: AudioWorkQueueActions,
    val library: AudioWorkLibraryActions,
    val equalizer: AudioWorkEqualizerActions,
)

internal fun audioWorkActions(viewModel: AudioWorkViewModel) = AudioWorkActions(
    transport = AudioWorkTransportActions(
        advanceQueue = viewModel::advanceQueue,
        playPrimaryAction = viewModel::playPrimaryAction,
        restartFromBeginning = viewModel::restartFromBeginning,
        selectTrack = viewModel::selectTrack,
        reload = viewModel::reload,
        seekTo = viewModel::seekTo,
        seekBy = viewModel::seekBy,
        skipToPreviousTrack = viewModel::skipToPreviousTrack,
        skipToNextTrack = viewModel::skipToNextTrack,
        cycleRepeatMode = viewModel::cycleRepeatMode,
        toggleShuffle = viewModel::toggleShuffle,
        openLyrics = viewModel::openLyrics,
    ),
    playback = AudioWorkPlaybackActions(
        retryPlayback = viewModel::retryPlayback,
        stopPlayback = viewModel::stopPlayback,
        setSleepTimerMinutes = viewModel::setSleepTimerMinutes,
        setSleepAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
        cancelSleepTimer = viewModel::cancelSleepTimer,
        setSpeed = viewModel::setSpeed,
        setSeekStepSeconds = viewModel::setSeekStepSeconds,
    ),
    queue = AudioWorkQueueActions(
        movePlaybackTrack = viewModel::movePlaybackTrack,
        removePlaybackTrack = viewModel::removePlaybackTrack,
        moveQueueItem = viewModel::moveQueueItem,
        removeQueueItem = viewModel::removeQueueItem,
    ),
    library = AudioWorkLibraryActions(
        setShelfMembership = viewModel::setShelfMembership,
        createShelfAndAdd = viewModel::createShelfAndAdd,
        toggleFavorite = viewModel::toggleFavorite,
        downloadToLibrary = viewModel::downloadToLibrary,
        deleteDownload = viewModel::deleteDownload,
    ),
    equalizer = AudioWorkEqualizerActions(
        setEqualizerEnabled = viewModel::setEqualizerEnabled,
        setEqualizerBand = viewModel::setEqualizerBand,
        applyEqualizerPreset = viewModel::applyEqualizerPreset,
    ),
)
