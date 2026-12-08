package com.raven.app.feature.player

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream

/** 音声作品详情页的静态内容 + 个人库状态 + 实时播放状态合并快照。 */
data class AudioWorkUiState(
    val route: RavenRoute.AudioWork,
    val isLoading: Boolean = true,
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
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val tracks: List<AudioTrackEntry> = emptyList(),
    val trackFolders: List<String> = emptyList(),
    val playbackStreams: List<VideoStream> = emptyList(),
    val lyricsOpen: Boolean = false,
    val editedStreams: List<VideoStream>? = null,
    val editedTrackLabels: List<String>? = null,
) {
    val siteId: SiteId get() = SiteId.of(route.siteId)
    val compositeKey: String get() = "${route.siteId}:${route.mediaId}"
    val resolvedMediaId: String get() = detail?.item?.id?.takeIf { it.isNotBlank() } ?: route.mediaId
    val resolvedCompositeKey: String get() = detail?.item?.compositeKey ?: compositeKey

    /** 当前正在加载/展示的作品是否就是播放器会话里的那一部（决定按钮形态：播放 vs 接管播放）。 */
    val isLoadedWorkActive: Boolean
        get() = matchesPlayback(playback)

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
