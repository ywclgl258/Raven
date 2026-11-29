package com.raven.app.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 播放列表中的单条音轨展示模型。 */
data class AudioTrackEntry(
    val index: Int,
    val title: String,
    val folder: String?,
    val quality: String,
)

/** 音声作品详情页的静态内容 + 实时播放状态合并快照。 */
data class AudioWorkUiState(
    val route: RavenRoute.AudioWork,
    val isLoading: Boolean = true,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val playback: AudioPlaybackState? = null,
) {
    val siteId: SiteId get() = SiteId.of(route.siteId)
    val compositeKey: String get() = "${route.siteId}:${route.mediaId}"
    val resolvedCompositeKey: String get() = detail?.item?.compositeKey ?: compositeKey

    /** 当前正在加载/展示的作品是否就是播放器会话里的那一部（决定按钮形态：播放 vs 接管播放）。 */
    val isLoadedWorkActive: Boolean
        get() {
            val activeKey = playback?.compositeKey ?: return false
            return activeKey == compositeKey || activeKey == resolvedCompositeKey
        }

    /** 本作品的完整音轨列表（直接来自详情解析结果，无需等待起播即可选择）。 */
    val tracks: List<AudioTrackEntry>
        get() {
            val streams = detail?.streams.orEmpty()
            if (streams.isNotEmpty()) {
                return streams.mapIndexed { index, stream ->
                    parseAudioTrackEntry(
                        index = index,
                        rawLabel = stream.label,
                        quality = stream.quality,
                    )
                }
            }
            if (isLoadedWorkActive) {
                return playback?.trackLabels.orEmpty().mapIndexed { index, label ->
                    parseAudioTrackEntry(index = index, rawLabel = label, quality = "")
                }
            }
            return emptyList()
        }

    /** 当前活跃音轨下标；本作品未处于播放会话时为 `-1`。 */
    val activeTrackIndex: Int
        get() = if (isLoadedWorkActive) playback?.currentTrackIndex ?: 0 else -1
}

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

/**
 * 音声（ASMR）作品详情与播放控制。
 *
 * 详情复用 `VideoSource.loadVideoDetail`（音声站的流就是音频文件 URL），播放走
 * [AudioPlaybackController]：离开本页浏览漫画/写真时继续后台播放。
 */
class AudioWorkViewModel(
    private val route: RavenRoute.AudioWork,
    private val siteRegistry: SiteRegistry,
    private val audioController: AudioPlaybackController,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
) : ViewModel() {

    private val workKey: String = "${route.siteId}:${route.mediaId}"

    private val contentState = MutableStateFlow(AudioWorkUiState(route = route))

    val uiState: StateFlow<AudioWorkUiState> =
        combine(contentState, audioController.state) { content, playback ->
            content.copy(playback = playback)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), contentState.value)

    init {
        load()
    }

    fun reload() {
        contentState.update { it.copy(isLoading = true, loadError = null) }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            try {
                val detail = withContext(dispatchers.io) { loadDetail() }
                val emptyStreamError = if (detail.streams.isEmpty()) "该作品暂无可播放的音频轨" else null
                contentState.update {
                    it.copy(isLoading = false, detail = detail, loadError = emptyStreamError)
                }
                // 首次进入（且播放器里没有这部作品）时自动起播；重进或从迷你栏回来时不打断当前会话。
                val activeKey = audioController.state.value?.compositeKey
                if (detail.streams.isNotEmpty() && activeKey != workKey && activeKey != detail.item.compositeKey) {
                    startPlayback(detail)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (error: SiteException) {
                contentState.update {
                    it.copy(isLoading = false, loadError = error.message.ifBlank { "加载失败" })
                }
            } catch (error: Throwable) {
                contentState.update {
                    it.copy(isLoading = false, loadError = error.message ?: "加载失败")
                }
            }
        }
    }

    private suspend fun loadDetail(): VideoDetail {
        val plugin = siteRegistry.get(SiteId.of(route.siteId))
            ?: throw SiteException.Unsupported("站点不可用：${route.siteId}")
        val source = plugin.videoSource
            ?: throw SiteException.Unsupported("站点不提供音声详情解析：${route.siteId}")
        val url = route.url.ifBlank {
            throw SiteException.Unsupported("缺少音声作品地址")
        }
        return source.loadVideoDetail(url)
    }

    /** 开始/接管播放：整部作品全部音轨装入播放列表，播完自动接下一轨。 */
    fun startPlayback(
        detail: VideoDetail? = uiState.value.detail,
        startTrackIndex: Int = 0,
    ) {
        val d = detail ?: return
        if (d.streams.isEmpty()) return
        audioController.play(
            AudioWorkPlayback(
                siteId = d.item.siteId,
                mediaId = d.item.id,
                workUrl = d.item.url.ifBlank { route.url },
                title = d.item.title,
                coverUrl = d.item.coverUrl,
                streams = d.streams,
                trackLabels = d.streams.map { it.label },
                startTrackIndex = startTrackIndex.coerceIn(0, d.streams.lastIndex),
            ),
        )
    }

    /** 点选播放列表中的任意音轨：未起播则直接从该轨起播，已在播则切轨并继续播放。 */
    fun selectTrack(index: Int) {
        val state = uiState.value
        val trackCount = state.tracks.size
        if (trackCount <= 0) return
        val target = index.coerceIn(0, trackCount - 1)
        if (!state.isLoadedWorkActive) {
            startPlayback(state.detail, startTrackIndex = target)
            return
        }
        audioController.seekToTrack(target)
        if (state.playback?.isPlaying != true) {
            audioController.resume()
        }
    }

    fun togglePlayPause() = audioController.togglePlayPause()

    fun seekTo(positionMs: Long) = audioController.seekTo(positionMs)

    fun seekBy(deltaMs: Long) = audioController.seekBy(deltaMs)

    fun seekToTrack(index: Int) = audioController.seekToTrack(index)

    fun setSpeed(speed: Float) = audioController.setSpeed(speed)

    fun clearPlaybackError() = audioController.clearError()

    /** 关闭播放并清掉迷你栏/通知。 */
    fun stopPlayback() = audioController.stop()

    companion object {
        fun createKey(route: RavenRoute.AudioWork): String =
            "audio_work_${route.siteId}_${route.mediaId}"
    }
}
