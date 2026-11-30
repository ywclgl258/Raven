package com.raven.app.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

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

/** 音声作品详情页的静态内容 + 个人库状态 + 实时播放状态合并快照。 */
data class AudioWorkUiState(
    val route: RavenRoute.AudioWork,
    val isLoading: Boolean = true,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val playback: AudioPlaybackState? = null,
    val savedResume: AudioResumeTarget? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val sleepTimer: AudioSleepTimerState = AudioSleepTimerState(),
    val preferredSpeed: Float = 1.0f,
    val isFavorite: Boolean = false,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val filteredRelated: List<MediaItem> = emptyList(),
) {
    val siteId: SiteId get() = SiteId.of(route.siteId)
    val compositeKey: String get() = "${route.siteId}:${route.mediaId}"
    val resolvedMediaId: String get() = detail?.item?.id?.takeIf { it.isNotBlank() } ?: route.mediaId
    val resolvedCompositeKey: String get() = detail?.item?.compositeKey ?: compositeKey

    /** 当前正在加载/展示的作品是否就是播放器会话里的那一部（决定按钮形态：播放 vs 接管播放）。 */
    val isLoadedWorkActive: Boolean
        get() {
            val activeKey = playback?.compositeKey ?: return false
            return activeKey == compositeKey || activeKey == resolvedCompositeKey
        }

    /** 后台是否正在播放另一部音声（进入本详情页不打断它，直到用户主动点击播放或选轨）。 */
    val hasOtherActiveAudio: Boolean
        get() = playback != null && !isLoadedWorkActive

    /** 当前有效倍速：已起播取实时播放器倍速，未起播展示用户预选倍速。 */
    val effectiveSpeed: Float
        get() = if (isLoadedWorkActive) playback?.speed ?: preferredSpeed else preferredSpeed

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

    /** 音轨按目录分组后的唯一目录列表（保序，供多目录作品快速筛选如 SE有 / SE無 / 特典）。 */
    val trackFolders: List<String>
        get() = tracks.mapNotNull { it.folder }.distinct()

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
    val sleepTimer: StateFlow<AudioSleepTimerState>
    fun play(request: AudioWorkPlayback)
    fun resume()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun seekToTrack(index: Int)
    fun setSpeed(speed: Float)
    fun setRepeatMode(mode: AudioRepeatMode)
    fun setSleepTimerMinutes(minutes: Int): Boolean
    fun setSleepAfterCurrentTrack()
    fun cancelSleepTimer()
    fun clearError()
    fun stop()
}

private class ControllerAudioWorkPlaybackPort(
    private val controller: AudioPlaybackController,
) : AudioWorkPlaybackPort {
    override val state: StateFlow<AudioPlaybackState?> get() = controller.state
    override val repeatMode: StateFlow<AudioRepeatMode> get() = controller.repeatMode
    override val sleepTimer: StateFlow<AudioSleepTimerState> get() = controller.sleepTimer
    override fun play(request: AudioWorkPlayback) = controller.play(request)
    override fun resume() = controller.resume()
    override fun pause() = controller.pause()
    override fun togglePlayPause() = controller.togglePlayPause()
    override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    override fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)
    override fun seekToTrack(index: Int) = controller.seekToTrack(index)
    override fun setSpeed(speed: Float) = controller.setSpeed(speed)
    override fun setRepeatMode(mode: AudioRepeatMode) = controller.setRepeatMode(mode)
    override fun setSleepTimerMinutes(minutes: Int): Boolean = controller.setSleepTimerMinutes(minutes)
    override fun setSleepAfterCurrentTrack() = controller.setSleepAfterCurrentTrack()
    override fun cancelSleepTimer() = controller.cancelSleepTimer()
    override fun clearError() = controller.clearError()
    override fun stop() = controller.stop()
}

private data class AudioRuntimeSlice(
    val playback: AudioPlaybackState? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val sleepTimer: AudioSleepTimerState = AudioSleepTimerState(),
)

private data class AudioPersonalSlice(
    val isFavorite: Boolean = false,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val blockedTerms: Set<String> = emptySet(),
    val cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
)

/**
 * 音声（ASMR）作品详情与播放控制。
 *
 * 详情复用 `VideoSource.loadVideoDetail`（音声站的流就是音频文件 URL），播放走
 * [AudioPlaybackController]：离开本页浏览漫画/写真时继续后台播放。
 * 完整接入收藏、自定义片单、听音进度持久化、屏蔽词过滤、标签缓存（遵守无痕）与私密空间门控。
 */
class AudioWorkViewModel internal constructor(
    private val route: RavenRoute.AudioWork,
    private val siteRegistry: SiteRegistry,
    private val playbackPort: AudioWorkPlaybackPort,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val favoriteRepository: FavoriteRepository? = null,
    private val shelfRepository: ShelfRepository? = null,
    private val historyRepository: HistoryRepository? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val blockedTermsRepository: BlockedTermsRepository? = null,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val preferencesRepository: PreferencesRepository? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    constructor(
        route: RavenRoute.AudioWork,
        siteRegistry: SiteRegistry,
        audioController: AudioPlaybackController,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
        favoriteRepository: FavoriteRepository? = null,
        shelfRepository: ShelfRepository? = null,
        historyRepository: HistoryRepository? = null,
        privateLibrary: PrivateLibraryAccess? = null,
        blockedTermsRepository: BlockedTermsRepository? = null,
        mediaTagCacheRepository: MediaTagCacheRepository? = null,
        tagDictionaryRepository: TagDictionaryRepository? = null,
        tagDictionary: TagDictionary = TagDictionary.default,
        preferencesRepository: PreferencesRepository? = null,
    ) : this(
        route = route,
        siteRegistry = siteRegistry,
        playbackPort = ControllerAudioWorkPlaybackPort(audioController),
        dispatchers = dispatchers,
        favoriteRepository = favoriteRepository,
        shelfRepository = shelfRepository,
        historyRepository = historyRepository,
        privateLibrary = privateLibrary,
        blockedTermsRepository = blockedTermsRepository,
        mediaTagCacheRepository = mediaTagCacheRepository,
        tagDictionaryRepository = tagDictionaryRepository,
        tagDictionary = tagDictionary,
        preferencesRepository = preferencesRepository,
    )

    private val siteId: SiteId = SiteId.of(route.siteId)
    private val workKey: String = "${route.siteId}:${route.mediaId}"

    private val contentState = MutableStateFlow(AudioWorkUiState(route = route))
    private val latestAppSettings = MutableStateFlow(AppSettings())
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val backgroundScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + dispatchers.io)
    }

    private var loadJob: Job? = null
    private var lastSavedTrackIndex: Int = -1
    private var lastSavedPositionMs: Long = -1L

    private val personalSliceFlow: Flow<AudioPersonalSlice> = run {
        val favFlow = favoriteRepository?.observeIsFavorite(siteId, FavoriteKind.AUDIO, route.mediaId)
            ?: flowOf(false)
        val shelvesFlow = shelfRepository?.observeShelvesWithSummary() ?: flowOf(emptyList())
        val containingFlow = shelfRepository?.observeContainingShelfIds(siteId, route.mediaId)
            ?.map { it.toSet() } ?: flowOf(emptySet())
        val blockedFlow = blockedTermsRepository?.observeEffectiveTermsBySite(siteId)
            ?.map { it.toSet() } ?: flowOf(emptySet())
        val cachedTagsFlow = mediaTagCacheRepository?.observeTagsBySite(siteId) ?: flowOf(emptyMap())
        val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)
        combine(
            combine(favFlow, shelvesFlow, containingFlow) { fav, shelves, containing ->
                Triple(fav, shelves, containing)
            },
            combine(blockedFlow, cachedTagsFlow, dictRevisionFlow) { blocked, cached, _ ->
                blocked to cached
            },
        ) { (fav, shelves, containing), (blocked, cached) ->
            AudioPersonalSlice(
                isFavorite = fav,
                shelves = shelves,
                containingShelfIds = containing,
                blockedTerms = blocked,
                cachedTagsByKey = cached,
            )
        }
    }

    private val runtimeSliceFlow: Flow<AudioRuntimeSlice> = combine(
        playbackPort.state,
        playbackPort.repeatMode,
        playbackPort.sleepTimer,
    ) { playback, repeatMode, sleepTimer ->
        AudioRuntimeSlice(
            playback = playback,
            repeatMode = repeatMode,
            sleepTimer = sleepTimer,
        )
    }

    val uiState: StateFlow<AudioWorkUiState> =
        combine(
            contentState,
            runtimeSliceFlow,
            personalSliceFlow,
            preferencesRepository?.settings ?: flowOf(AppSettings()),
        ) { content, runtime, personal, appSettings ->
            latestAppSettings.value = appSettings
            val effectiveBlocked = if (appSettings.blockedTermsEnabled) personal.blockedTerms else emptySet()
            val rawRelated = content.detail?.related.orEmpty()
            val filteredRelated = if (effectiveBlocked.isEmpty()) {
                rawRelated
            } else {
                rawRelated.filter { related ->
                    ContentFilter.isAllowed(
                        item = related,
                        blockedTerms = effectiveBlocked,
                        tagDictionary = tagDictionary,
                        extraTags = personal.cachedTagsByKey[related.compositeKey].orEmpty(),
                    )
                }
            }
            content.copy(
                playback = runtime.playback,
                repeatMode = runtime.repeatMode,
                sleepTimer = runtime.sleepTimer,
                isFavorite = personal.isFavorite,
                shelves = personal.shelves,
                containingShelfIds = personal.containingShelfIds,
                filteredRelated = filteredRelated,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), contentState.value)

    init {
        observeListeningProgress()
        load()
    }

    fun reload() {
        contentState.update { it.copy(isLoading = true, loadError = null) }
        load()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                if (privateLibrary?.snapshot()?.allowsMedia(siteId, route.mediaId) == false) {
                    contentState.update {
                        it.copy(isLoading = false, loadError = "请先解锁私密空间后查看该音声作品")
                    }
                    return@launch
                }
                val detail = withContext(dispatchers.io) {
                    loadAudioWorkDetail(siteRegistry, siteId, route)
                }
                val resolvedMediaId = detail.item.id.ifBlank { route.mediaId }
                val emptyStreamError = if (detail.streams.isEmpty()) "该作品暂无可播放的音频轨" else null
                // 音声详情默认保持待播/浏览态（绝不自动起播），仅预读历史听音进度供用户显式点击播放时续播。
                val saved = if (detail.streams.isNotEmpty()) {
                    loadSavedAudioProgress(historyRepository, dispatchers, siteId, resolvedMediaId, route.mediaId)
                } else {
                    null
                }
                val (resumeTrack, resumePosMs) = resolveAudioResumeTarget(saved, detail.streams.size)
                val resumeTarget = if (detail.streams.isNotEmpty() && (resumeTrack > 0 || resumePosMs > 0L)) {
                    AudioResumeTarget(
                        trackIndex = resumeTrack,
                        positionMs = resumePosMs,
                    )
                } else {
                    null
                }
                contentState.update {
                    it.copy(
                        isLoading = false,
                        detail = detail,
                        loadError = emptyStreamError,
                        savedResume = resumeTarget,
                    )
                }
                cacheDetailTagsIfAllowed(resolvedMediaId, detail)
            } catch (ce: CancellationException) {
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

    private suspend fun isIncognitoNow(): Boolean {
        if (latestAppSettings.value.isIncognitoForSite(siteId)) return true
        val repo = preferencesRepository ?: return false
        return runCatching { repo.currentSettings().isIncognitoForSite(siteId) }.getOrDefault(false)
    }

    private fun cacheDetailTagsIfAllowed(resolvedMediaId: String, detail: VideoDetail) {
        val repo = mediaTagCacheRepository ?: return
        if (siteId.isLocal || resolvedMediaId.isBlank()) return
        val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
        if (allTags.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            if (!isIncognitoNow()) {
                runCatching { repo.upsertTags(siteId, resolvedMediaId, allTags) }
            }
        }
    }

    private fun observeListeningProgress() {
        val repo = historyRepository ?: return
        viewModelScope.launch {
            playbackPort.state.collect { playback ->
                if (playback == null || !isSameAudioWork(playback, workKey, contentState.value.resolvedCompositeKey)) {
                    return@collect
                }
                if (playback.positionMs <= 0L && playback.currentTrackIndex == 0) return@collect
                val trackChanged = playback.currentTrackIndex != lastSavedTrackIndex
                val posDelta = abs(playback.positionMs - lastSavedPositionMs)
                if (!trackChanged && playback.isPlaying && posDelta < AUDIO_PROGRESS_SAVE_DELTA_MS) {
                    return@collect
                }
                persistListeningProgress(repo, playback)
            }
        }
    }

    private suspend fun persistListeningProgress(
        repo: HistoryRepository,
        playback: AudioPlaybackState,
    ) {
        if (isIncognitoNow()) return
        if (privateLibrary?.snapshot()?.allowsMedia(siteId, playback.mediaId) == false) return
        val detailItem = contentState.value.detail?.item
        val totalTracks = playback.trackLabels.size.coerceAtLeast(1)
        val completed = playback.currentTrackIndex >= totalTracks - 1 &&
            playback.durationMs > 0L &&
            playback.positionMs >= (playback.durationMs * 0.95).toLong()
        val snapshot = WatchProgress(
            siteId = siteId,
            mediaId = detailItem?.id?.takeIf { it.isNotBlank() } ?: route.mediaId,
            url = detailItem?.url?.takeIf { it.isNotBlank() } ?: playback.workUrl.ifBlank { route.url },
            title = detailItem?.title?.takeIf { it.isNotBlank() } ?: playback.title.ifBlank { route.title },
            coverUrl = detailItem?.coverUrl?.takeIf { it.isNotBlank() } ?: playback.coverUrl.ifBlank { route.coverUrl },
            positionMs = playback.positionMs.coerceAtLeast(0L),
            durationMs = playback.durationMs.coerceAtLeast(0L),
            updatedAt = clockMs(),
            completed = completed,
            quality = "$TRACK_QUALITY_PREFIX${playback.currentTrackIndex}",
        )
        withContext(NonCancellable + dispatchers.io) {
            runCatching { repo.saveWatchProgress(snapshot) }
        }
        lastSavedTrackIndex = playback.currentTrackIndex
        lastSavedPositionMs = playback.positionMs
        contentState.update {
            it.copy(
                savedResume = if (completed) {
                    null
                } else {
                    AudioResumeTarget(
                        trackIndex = playback.currentTrackIndex,
                        positionMs = playback.positionMs.coerceAtLeast(0L),
                    )
                },
            )
        }
    }

    // ---- Personal Library Actions (Favorite & Custom Shelves) ----

    fun toggleFavorite() {
        val repo = favoriteRepository ?: return
        val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
        viewModelScope.launch {
            val added = repo.toggle(
                FavoriteItem(
                    siteId = siteId,
                    targetId = route.mediaId,
                    kind = FavoriteKind.AUDIO,
                    title = item.title,
                    url = item.url.ifBlank { route.url },
                    coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                    addedAt = clockMs(),
                ),
            )
            _messages.tryEmit(if (added) "已收藏音声作品" else "已取消收藏")
        }
    }

    fun setShelfMembership(shelfId: String, add: Boolean) {
        val repo = shelfRepository ?: return
        val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
        viewModelScope.launch(dispatchers.io) {
            if (add) {
                repo.addItem(
                    shelfId = shelfId,
                    item = ShelfItem(
                        shelfId = shelfId,
                        siteId = siteId,
                        mediaId = route.mediaId,
                        url = item.url.ifBlank { route.url },
                        kind = MediaKind.AUDIO,
                        title = item.title,
                        coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                        addedAt = clockMs(),
                    ),
                )
            } else {
                repo.removeItem(shelfId, siteId, route.mediaId)
            }
        }
    }

    fun createShelfAndAdd(name: String) {
        val repo = shelfRepository ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
        viewModelScope.launch(dispatchers.io) {
            val created = repo.createShelf(name = trimmed)
            repo.addItem(
                shelfId = created.id,
                item = ShelfItem(
                    shelfId = created.id,
                    siteId = siteId,
                    mediaId = route.mediaId,
                    url = item.url.ifBlank { route.url },
                    kind = MediaKind.AUDIO,
                    title = item.title,
                    coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                    addedAt = clockMs(),
                ),
            )
            _messages.tryEmit("已加入片单「${created.name}」")
        }
    }

    // ---- Transport Controls ----

    /** 主播放/暂停入口：已激活则切换播放/暂停（出错时重试）；未激活则优先从上次听音进度续播。 */
    fun playPrimaryAction() {
        val state = uiState.value
        if (state.isLoadedWorkActive) {
            if (state.playback?.errorMessage != null) {
                retryPlayback()
            } else {
                playbackPort.togglePlayPause()
            }
            return
        }
        val resume = state.savedResume
        startPlayback(
            detail = state.detail,
            startTrackIndex = resume?.trackIndex ?: 0,
            startPositionMs = resume?.positionMs ?: 0L,
        )
    }

    /** 忽略历史进度，从第 1 轨开头重新开始播放。 */
    fun restartFromBeginning() {
        startPlayback(
            detail = uiState.value.detail,
            startTrackIndex = 0,
            startPositionMs = 0L,
        )
    }

    /** 播放失败时清除错误并重新拉起当前音轨。 */
    fun retryPlayback() {
        val state = uiState.value
        playbackPort.clearError()
        val detail = state.detail
        if (detail == null) {
            reload()
            return
        }
        val playback = state.playback
        if (state.isLoadedWorkActive && playback != null) {
            startPlayback(
                detail = detail,
                startTrackIndex = playback.currentTrackIndex,
                startPositionMs = playback.positionMs,
            )
        } else {
            playPrimaryAction()
        }
    }

    /** 开始/接管播放：整部作品全部音轨装入播放列表，播完按当前循环模式衔接。 */
    fun startPlayback(
        detail: VideoDetail? = uiState.value.detail,
        startTrackIndex: Int = 0,
        startPositionMs: Long = 0L,
    ) {
        val d = detail ?: return
        if (d.streams.isEmpty()) return
        val speed = contentState.value.preferredSpeed
        playbackPort.play(
            AudioWorkPlayback(
                siteId = d.item.siteId,
                mediaId = d.item.id,
                workUrl = d.item.url.ifBlank { route.url },
                title = d.item.title,
                coverUrl = d.item.coverUrl,
                streams = d.streams,
                trackLabels = d.streams.map { it.label },
                startTrackIndex = startTrackIndex.coerceIn(0, d.streams.lastIndex),
                startPositionMs = startPositionMs.coerceAtLeast(0L),
            ),
        )
        if (abs(speed - 1.0f) >= 0.01f) {
            playbackPort.setSpeed(speed)
        }
    }

    /** 点选播放列表中的任意音轨：未起播则直接从该轨起播，已在播则切轨并继续播放。 */
    fun selectTrack(index: Int) {
        val state = uiState.value
        val trackCount = state.tracks.size
        if (trackCount <= 0) return
        val target = index.coerceIn(0, trackCount - 1)
        if (!state.isLoadedWorkActive) {
            startPlayback(state.detail, startTrackIndex = target, startPositionMs = 0L)
            return
        }
        playbackPort.seekToTrack(target)
        if (state.playback?.isPlaying != true) {
            playbackPort.resume()
        }
    }

    fun skipToPreviousTrack() {
        val state = uiState.value
        val trackCount = state.tracks.size
        if (trackCount <= 1 || !state.isLoadedWorkActive) return
        val currentIndex = state.activeTrackIndex.coerceIn(0, trackCount - 1)
        val target = when {
            currentIndex > 0 -> currentIndex - 1
            state.repeatMode == AudioRepeatMode.REPEAT_ALL -> trackCount - 1
            else -> return
        }
        selectTrack(target)
    }

    fun skipToNextTrack() {
        val state = uiState.value
        val trackCount = state.tracks.size
        if (trackCount <= 1) return
        if (!state.isLoadedWorkActive) {
            playPrimaryAction()
            return
        }
        val currentIndex = state.activeTrackIndex.coerceIn(0, trackCount - 1)
        val target = when {
            currentIndex < trackCount - 1 -> currentIndex + 1
            state.repeatMode == AudioRepeatMode.REPEAT_ALL -> 0
            else -> return
        }
        selectTrack(target)
    }

    fun togglePlayPause() = playbackPort.togglePlayPause()

    fun seekTo(positionMs: Long) = playbackPort.seekTo(positionMs)

    fun seekBy(deltaMs: Long) = playbackPort.seekBy(deltaMs)

    fun seekToTrack(index: Int) = playbackPort.seekToTrack(index)

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(AudioPlaybackController.MIN_SPEED, AudioPlaybackController.MAX_SPEED)
        contentState.update { it.copy(preferredSpeed = clamped) }
        playbackPort.setSpeed(clamped)
    }

    fun cycleRepeatMode() {
        val next = playbackPort.repeatMode.value.next()
        setRepeatMode(next)
    }

    fun setRepeatMode(mode: AudioRepeatMode) {
        playbackPort.setRepeatMode(mode)
        _messages.tryEmit("播放模式：${mode.label}")
    }

    fun setSleepTimerMinutes(minutes: Int) {
        if (playbackPort.setSleepTimerMinutes(minutes)) {
            _messages.tryEmit("已设置 ${minutes} 分钟后暂停播放")
        } else {
            _messages.tryEmit(
                "睡眠定时支持 ${AudioPlaybackController.MIN_SLEEP_MINUTES} 至 ${AudioPlaybackController.MAX_SLEEP_MINUTES} 分钟",
            )
        }
    }

    fun setSleepAfterCurrentTrack() {
        playbackPort.setSleepAfterCurrentTrack()
        _messages.tryEmit("将在本轨播完后自动暂停")
    }

    fun cancelSleepTimer() {
        if (!playbackPort.sleepTimer.value.isActive) return
        playbackPort.cancelSleepTimer()
        _messages.tryEmit("已取消睡眠定时")
    }

    fun clearPlaybackError() = playbackPort.clearError()

    /** 关闭播放并清掉迷你栏/通知。 */
    fun stopPlayback() {
        playbackPort.stop()
        contentState.update { it.copy(preferredSpeed = 1.0f) }
        _messages.tryEmit("已停止音声播放")
    }

    override fun onCleared() {
        loadJob?.cancel()
        val repo = historyRepository
        val playback = playbackPort.state.value
        if (repo != null && playback != null &&
            isSameAudioWork(playback, workKey, contentState.value.resolvedCompositeKey) &&
            (playback.positionMs > 0L || playback.currentTrackIndex > 0)
        ) {
            backgroundScope.launch {
                runCatching { persistListeningProgress(repo, playback) }
            }
        }
        super.onCleared()
    }

    companion object {
        private const val AUDIO_PROGRESS_SAVE_DELTA_MS: Long = 3_000L
        internal const val TRACK_QUALITY_PREFIX: String = "track:"
        val AUDIO_SPEED_PRESETS: List<Float> = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f, 2.0f)
        val AUDIO_SLEEP_TIMER_PRESETS_MINUTES: List<Int> = listOf(15, 30, 45, 60, 90)

        internal fun resolveAudioResumeTarget(
            saved: WatchProgress?,
            trackCount: Int,
        ): Pair<Int, Long> {
            if (saved == null || trackCount <= 0) return 0 to 0L
            val parsedTrack = saved.quality
                ?.removePrefix(TRACK_QUALITY_PREFIX)
                ?.toIntOrNull()
                ?.coerceIn(0, trackCount - 1)
                ?: 0
            val isLastTrack = parsedTrack >= trackCount - 1
            if (isLastTrack && !CompletionPolicy.isWatchResumable(saved)) {
                return 0 to 0L
            }
            return parsedTrack to saved.positionMs.coerceAtLeast(0L)
        }

        fun createKey(route: RavenRoute.AudioWork): String =
            "audio_work_${route.siteId}_${route.mediaId}"
    }
}

private suspend fun loadAudioWorkDetail(
    siteRegistry: SiteRegistry,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): VideoDetail {
    val plugin = siteRegistry.get(siteId)
        ?: throw SiteException.Unsupported("站点不可用：${route.siteId}")
    val source = plugin.videoSource
        ?: throw SiteException.Unsupported("站点不提供音声详情解析：${route.siteId}")
    val url = route.url.ifBlank {
        throw SiteException.Unsupported("缺少音声作品地址")
    }
    return source.loadVideoDetail(url)
}

private suspend fun loadSavedAudioProgress(
    historyRepository: HistoryRepository?,
    dispatchers: AppDispatchers,
    siteId: SiteId,
    resolvedMediaId: String,
    routeMediaId: String,
): WatchProgress? {
    val repo = historyRepository ?: return null
    return runCatching {
        withContext(dispatchers.io) {
            repo.getWatchProgress(siteId, resolvedMediaId)
                ?: if (resolvedMediaId != routeMediaId) repo.getWatchProgress(siteId, routeMediaId) else null
        }
    }.getOrNull()
}

private fun isSameAudioWork(
    playback: AudioPlaybackState,
    workKey: String,
    resolvedKey: String,
): Boolean = playback.compositeKey == workKey || playback.compositeKey == resolvedKey

private fun resolveAudioMediaItem(
    detailItem: MediaItem?,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): MediaItem = detailItem ?: MediaItem(
    siteId = siteId,
    id = route.mediaId,
    url = route.url,
    kind = MediaKind.AUDIO,
    title = route.title.ifBlank { route.mediaId },
    coverUrl = route.coverUrl,
)
