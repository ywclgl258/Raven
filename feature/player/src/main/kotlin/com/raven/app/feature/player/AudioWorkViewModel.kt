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

/** 音声作品详情页的静态内容 + 个人库状态 + 实时播放状态合并快照。 */
data class AudioWorkUiState(
    val route: RavenRoute.AudioWork,
    val isLoading: Boolean = true,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val playback: AudioPlaybackState? = null,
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

/** Narrow playback port enabling pure-JVM unit tests of [AudioWorkViewModel]. */
internal interface AudioWorkPlaybackPort {
    val state: StateFlow<AudioPlaybackState?>
    fun play(request: AudioWorkPlayback)
    fun resume()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun seekToTrack(index: Int)
    fun setSpeed(speed: Float)
    fun clearError()
    fun stop()
}

private class ControllerAudioWorkPlaybackPort(
    private val controller: AudioPlaybackController,
) : AudioWorkPlaybackPort {
    override val state: StateFlow<AudioPlaybackState?> get() = controller.state
    override fun play(request: AudioWorkPlayback) = controller.play(request)
    override fun resume() = controller.resume()
    override fun togglePlayPause() = controller.togglePlayPause()
    override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    override fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)
    override fun seekToTrack(index: Int) = controller.seekToTrack(index)
    override fun setSpeed(speed: Float) = controller.setSpeed(speed)
    override fun clearError() = controller.clearError()
    override fun stop() = controller.stop()
}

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

    val uiState: StateFlow<AudioWorkUiState> =
        combine(
            contentState,
            playbackPort.state,
            personalSliceFlow,
            preferencesRepository?.settings ?: flowOf(AppSettings()),
        ) { content, playback, personal, appSettings ->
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
                playback = playback,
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
                val detail = withContext(dispatchers.io) { loadDetail() }
                val resolvedMediaId = detail.item.id.ifBlank { route.mediaId }
                val emptyStreamError = if (detail.streams.isEmpty()) "该作品暂无可播放的音频轨" else null
                contentState.update {
                    it.copy(isLoading = false, detail = detail, loadError = emptyStreamError)
                }
                cacheDetailTagsIfAllowed(resolvedMediaId, detail)

                // 首次进入（且播放器里没有这部作品）时自动起播；若有可续播听音进度则恢复到上次音轨和位置。
                val activeKey = playbackPort.state.value?.compositeKey
                if (detail.streams.isNotEmpty() && activeKey != workKey && activeKey != detail.item.compositeKey) {
                    val saved = loadSavedListeningProgress(resolvedMediaId)
                    val (resumeTrack, resumePosMs) = resolveAudioResumeTarget(saved, detail.streams.size)
                    startPlayback(detail, startTrackIndex = resumeTrack, startPositionMs = resumePosMs)
                }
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

    private suspend fun loadDetail(): VideoDetail {
        val plugin = siteRegistry.get(siteId)
            ?: throw SiteException.Unsupported("站点不可用：${route.siteId}")
        val source = plugin.videoSource
            ?: throw SiteException.Unsupported("站点不提供音声详情解析：${route.siteId}")
        val url = route.url.ifBlank {
            throw SiteException.Unsupported("缺少音声作品地址")
        }
        return source.loadVideoDetail(url)
    }

    private suspend fun loadSavedListeningProgress(resolvedMediaId: String): WatchProgress? {
        val repo = historyRepository ?: return null
        return runCatching {
            withContext(dispatchers.io) {
                repo.getWatchProgress(siteId, resolvedMediaId)
                    ?: if (resolvedMediaId != route.mediaId) repo.getWatchProgress(siteId, route.mediaId) else null
            }
        }.getOrNull()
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
                if (playback == null || !isSameWork(playback)) return@collect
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
    }

    private fun isSameWork(playback: AudioPlaybackState): Boolean {
        val resolvedKey = contentState.value.resolvedCompositeKey
        return playback.compositeKey == workKey || playback.compositeKey == resolvedKey
    }

    private fun currentMediaItem(): MediaItem {
        val detailItem = contentState.value.detail?.item
        return detailItem ?: MediaItem(
            siteId = siteId,
            id = route.mediaId,
            url = route.url,
            kind = MediaKind.AUDIO,
            title = route.title.ifBlank { route.mediaId },
            coverUrl = route.coverUrl,
        )
    }

    // ---- Personal Library Actions (Favorite & Custom Shelves) ----

    fun toggleFavorite() {
        val repo = favoriteRepository ?: return
        val item = currentMediaItem()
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
        val item = currentMediaItem()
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
        val item = currentMediaItem()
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

    /** 开始/接管播放：整部作品全部音轨装入播放列表，播完自动接下一轨。 */
    fun startPlayback(
        detail: VideoDetail? = uiState.value.detail,
        startTrackIndex: Int = 0,
        startPositionMs: Long = 0L,
    ) {
        val d = detail ?: return
        if (d.streams.isEmpty()) return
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
        playbackPort.seekToTrack(target)
        if (state.playback?.isPlaying != true) {
            playbackPort.resume()
        }
    }

    fun togglePlayPause() = playbackPort.togglePlayPause()

    fun seekTo(positionMs: Long) = playbackPort.seekTo(positionMs)

    fun seekBy(deltaMs: Long) = playbackPort.seekBy(deltaMs)

    fun seekToTrack(index: Int) = playbackPort.seekToTrack(index)

    fun setSpeed(speed: Float) = playbackPort.setSpeed(speed)

    fun clearPlaybackError() = playbackPort.clearError()

    /** 关闭播放并清掉迷你栏/通知。 */
    fun stopPlayback() = playbackPort.stop()

    override fun onCleared() {
        loadJob?.cancel()
        val repo = historyRepository
        val playback = playbackPort.state.value
        if (repo != null && playback != null && isSameWork(playback) &&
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
