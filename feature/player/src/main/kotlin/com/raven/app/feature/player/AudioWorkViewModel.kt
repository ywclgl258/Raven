package com.raven.app.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.decodeAudioEqualizerBands
import com.raven.app.core.media.playback.isLocalAudioFile
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 音声（ASMR）作品详情与播放控制。
 *
 * 详情复用 `VideoSource.loadVideoDetail`（音声站的流就是音频文件 URL），播放走
 * [AudioPlaybackController]：离开本页浏览漫画/写真时继续后台播放。
 * 完整接入收藏、自定义片单、听音进度持久化、标签缓存（遵守无痕）与私密空间门控。
 */
class AudioWorkViewModel internal constructor(
    internal val route: RavenRoute.AudioWork,
    internal val siteRegistry: SiteRegistry,
    internal val playbackPort: AudioWorkPlaybackPort,
    internal val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    internal val repositories: AudioWorkRepositories = AudioWorkRepositories(),
    internal val clockMs: () -> Long = System::currentTimeMillis,
    internal val queueStore: PlaybackQueueStore? = null,
    internal val downloadCoordinatorProvider: (() -> com.raven.app.core.media.download.DownloadCoordinator)? = null,
) : ViewModel() {

    internal val favoriteRepository: FavoriteRepository? = repositories.favoriteRepository
    internal val shelfRepository: ShelfRepository? = repositories.shelfRepository
    internal val historyRepository: HistoryRepository? = repositories.historyRepository
    internal val privateLibrary: PrivateLibraryAccess? = repositories.privateLibrary
    internal val mediaTagCacheRepository: MediaTagCacheRepository? = repositories.mediaTagCacheRepository
    internal val preferencesRepository: PreferencesRepository? = repositories.preferencesRepository
    internal val sessionStore = repositories.sessionStore
    internal val detailCache: WorkDetailCache? = repositories.detailCache

    constructor(
        route: RavenRoute.AudioWork,
        siteRegistry: SiteRegistry,
        audioController: AudioPlaybackController,
        queueStore: PlaybackQueueStore? = null,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
        favoriteRepository: FavoriteRepository? = null,
        shelfRepository: ShelfRepository? = null,
        historyRepository: HistoryRepository? = null,
        privateLibrary: PrivateLibraryAccess? = null,
        mediaTagCacheRepository: MediaTagCacheRepository? = null,
        preferencesRepository: PreferencesRepository? = null,
        downloadCoordinator: com.raven.app.core.media.download.DownloadCoordinator? = null,
    ) : this(
        route = route,
        siteRegistry = siteRegistry,
        playbackPort = ControllerAudioWorkPlaybackPort(audioController),
        queueStore = queueStore,
        dispatchers = dispatchers,
        repositories = AudioWorkRepositories(
            favoriteRepository = favoriteRepository,
            shelfRepository = shelfRepository,
            historyRepository = historyRepository,
            privateLibrary = privateLibrary,
            mediaTagCacheRepository = mediaTagCacheRepository,
            preferencesRepository = preferencesRepository,
        ),
        downloadCoordinatorProvider = downloadCoordinator?.let { { it } },
    )

    internal val siteId: SiteId = SiteId.of(route.siteId)

    val queue = queueStore?.currentSession?.map { session ->
        session?.takeIf { it.token == route.queueToken && it.currentItem?.id == route.mediaId && it.currentItem?.siteId == siteId }
    } ?: flowOf(null)

    internal val maskedRoute get() = route.copy(url = "", title = "", coverUrl = "")
    internal val contentState = MutableStateFlow(AudioWorkUiState(route = if (privateLibrary == null) route else maskedRoute))
    internal val downloads = AudioWorkDownloads(siteId, siteRegistry, viewModelScope, dispatchers.io) {
        contentState.value.detail?.takeIf {
            privateLibrary == null || privateLibrary.snapshot()?.allowsMedia(siteId, route.mediaId) == true
        }
    }

    internal val latestAppSettings = MutableStateFlow(AppSettings())
    internal val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    internal val libraryDownload = AudioWorkLibraryDownload(
        coordinatorProvider = downloadCoordinatorProvider,
        downloads = downloads,
        detail = { contentState.value.detail },
        scope = viewModelScope,
        message = { _messages.emit(it) },
    )
    val canDownloadAudio: Boolean get() = libraryDownload.available
    fun downloadToLibrary() = libraryDownload.enqueue()

    private var removalJob: Job? = null

    internal fun deleteDownload(item: DownloadItem) {
        if (removalJob?.isActive == true) return
        val coordinator = downloadCoordinatorProvider?.invoke() ?: return
        val state = uiState.value
        if (item != state.completedDownload || item.mediaId != state.resolvedMediaId || item.siteId != siteId) return
        removalJob = viewModelScope.launch {
            val removed = suspendRunCatching { coordinator.deleteCompleted(item) }.getOrElse {
                _messages.emit(it.message ?: "删除离线下载失败")
                return@launch
            }
            if (!removed) {
                _messages.emit("下载状态已变化，请重新确认")
                return@launch
            }
            if (state.usesDownloadedAudio(playbackPort.state.value)) playbackPort.stop()
            _messages.emit("已删除离线下载")
        }
    }

    internal var loadJob: Job? = null
    internal var playlist = AudioWorkPlaylist()

    private val personalSliceFlow: Flow<AudioPersonalSlice> = run {
        val favFlow = favoriteRepository?.observeIsFavorite(siteId, com.raven.app.core.model.FavoriteKind.AUDIO, route.mediaId)
            ?: flowOf(false)
        val shelvesFlow = shelfRepository?.observeShelvesWithSummary() ?: flowOf(emptyList())
        val containingFlow = shelfRepository?.observeContainingShelfIds(siteId, route.mediaId)
            ?.map { it.toSet() } ?: flowOf(emptySet())
        combine(favFlow, shelvesFlow, containingFlow, ::AudioPersonalSlice)
    }

    private val structuralPlaybackFlow: Flow<AudioPlaybackState?> =
        playbackPort.state
            .map { playback ->
                if (playback == null || playback.positionMs == 0L) {
                    playback
                } else {
                    playback.copy(positionMs = 0L)
                }
            }
            .distinctUntilChanged()

    private val structuralSleepTimerFlow: Flow<AudioSleepTimerState> =
        playbackPort.sleepTimer
            .map { timer ->
                if (timer.remainingMs == 0L) {
                    timer
                } else {
                    timer.copy(remainingMs = 0L)
                }
            }
            .distinctUntilChanged()

    private val structuralRuntimeSliceFlow: Flow<AudioRuntimeSlice> = combine(
        structuralPlaybackFlow,
        playbackPort.repeatMode,
        playbackPort.shuffleMode,
        structuralSleepTimerFlow,
    ) { playback, repeatMode, shuffleMode, sleepTimer ->
        AudioRuntimeSlice(
            playback = playback,
            repeatMode = repeatMode,
            shuffleMode = shuffleMode,
            sleepTimer = sleepTimer,
        )
    }.distinctUntilChanged()

    /** 仅暴露结构性与元数据变更（位置与睡眠倒计时字段归零），防止播放进度与倒计时 tick 驱动重算与整页重组。 */
    val structuralUiState: StateFlow<AudioWorkUiState> =
        combine(
            contentState,
            structuralRuntimeSliceFlow,
            personalSliceFlow,
            preferencesRepository?.settings ?: flowOf(AppSettings()),
        ) { content, runtime, personal, appSettings ->
            latestAppSettings.value = appSettings
            val streams = content.editedStreams ?: content.detail?.streams.orEmpty()
            val labels = content.editedTrackLabels ?: if (streams.isEmpty() && content.matchesPlayback(runtime.playback)) {
                runtime.playback?.trackLabels.orEmpty()
            } else {
                emptyList()
            }
            if (streams != playlist.streams || labels != playlist.labels) {
                playlist = AudioWorkPlaylist(streams, labels)
            }
            content.copy(
                playback = runtime.playback,
                autoContinueQueue = appSettings.autoContinueQueue,
                repeatMode = runtime.repeatMode,
                shuffleMode = runtime.shuffleMode,
                sleepTimer = runtime.sleepTimer,
                audioSeekStepSeconds = appSettings.audioSeekStepSeconds,
                isFavorite = personal.isFavorite,
                shelves = personal.shelves,
                containingShelfIds = personal.containingShelfIds,
                tracks = playlist.tracks,
                trackFolders = playlist.folders,
                playbackStreams = streams,
            )
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), contentState.value)

    /** 高频进度快照流，仅由进度条、实时字幕与同步歌词局部订阅。 */
    val playbackProgress: StateFlow<AudioProgressSnapshot> =
        combine(contentState, playbackPort.state) { content, playback ->
            if (content.matchesPlayback(playback) && playback != null) {
                AudioProgressSnapshot(positionMs = playback.positionMs, durationMs = playback.durationMs)
            } else {
                AudioProgressSnapshot(positionMs = content.savedResume?.positionMs ?: 0L, durationMs = 0L)
            }
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AudioProgressSnapshot())

    /** 实时睡眠定时状态流，仅由定时弹窗与状态行局部订阅。 */
    val sleepTimerState: StateFlow<AudioSleepTimerState> = playbackPort.sleepTimer

    private fun mergeAudioUiState(
        structural: AudioWorkUiState,
        livePlayback: AudioPlaybackState?,
        sleepTimer: AudioSleepTimerState,
    ): AudioWorkUiState {
        val currentPlayback = structural.playback
        val mergedPlayback = if (
            currentPlayback != null &&
            livePlayback != null &&
            structural.matchesPlayback(currentPlayback) &&
            structural.matchesPlayback(livePlayback)
        ) {
            currentPlayback.copy(positionMs = livePlayback.positionMs)
        } else {
            currentPlayback
        }
        return structural.copy(
            playback = mergedPlayback,
            sleepTimer = sleepTimer,
        )
    }

    val uiState: StateFlow<AudioWorkUiState> = DerivedStateFlow(
        getValue = {
            mergeAudioUiState(
                structural = structuralUiState.value,
                livePlayback = playbackPort.state.value,
                sleepTimer = playbackPort.sleepTimer.value,
            )
        },
        flow = combine(
            structuralUiState,
            playbackPort.state,
            playbackPort.sleepTimer,
            ::mergeAudioUiState,
        ),
    )

    init {
        loadContent()
        loadStoredPlaybackSpeed()
        val coordinator = downloadCoordinatorProvider?.invoke()
        if (coordinator != null && !siteId.isLocal) {
            viewModelScope.launch {
                contentState.map { state ->
                    state.resolvedMediaId.takeIf { state.detail != null && !state.isLoading }
                }.distinctUntilChanged().collectLatest { id ->
                    if (id == null) return@collectLatest
                    coordinator.observeCompletedFile(siteId, id, DownloadKind.AUDIO).collectLatest { item ->
                        val local = if (item == null) emptyList() else suspendRunCatching {
                            withContext(dispatchers.io) { libraryDownload.offlineStreams(siteId, id) }
                        }.getOrElse {
                            _messages.emit(it.message ?: "读取离线音轨失败")
                            emptyList()
                        }
                        if (contentState.value.resolvedMediaId == id) applyAudioDownload(item, local)
                    }
                }
            }
        }
    }

    /** Update the queue for the next start without restarting an active player. */
    internal fun applyAudioDownload(item: DownloadItem?, local: List<VideoStream>) {
        val current = contentState.value
        val detail = current.detail ?: return
        if (item == null && (route.offlineOnly || detail.streams.any { it.isLocalAudioFile })) {
            loadJob?.cancel()
            contentState.update {
                it.copy(
                    detail = null, editedStreams = null, editedTrackLabels = null, completedDownload = null,
                    isLoading = !route.offlineOnly, offlineCopyDeleted = route.offlineOnly, loadError = null,
                )
            }
            if (!route.offlineOnly) loadContent()
            return
        }
        contentState.update { state ->
            if (local.isEmpty() || detail.streams == local) {
                state.copy(completedDownload = item)
            } else {
                val replacements = if (state.editedStreams != null || state.savedResume != null) {
                    localAudioReplacements(detail.streams, local)
                } else emptyMap()
                val edited = state.editedStreams?.map { track -> replacements[track] ?: track }
                val resume = state.savedResume?.let { saved ->
                    if (edited != null) saved else {
                        val previous = detail.streams.getOrNull(saved.trackIndex)
                        previous?.let(replacements::get)?.let { saved.copy(trackIndex = local.indexOf(it)) }
                    }
                }
                state.copy(
                    completedDownload = item, detail = detail.copy(streams = local), editedStreams = edited,
                    editedTrackLabels = edited?.map { it.label },
                    savedResume = resume, loadError = null,
                )
            }
        }
    }

    /** Seeds pre-play speed and equalizer controls from persisted AppSettings values. */
    private fun loadStoredPlaybackSpeed() {
        val repository = preferencesRepository ?: return
        viewModelScope.launch(dispatchers.io) {
            val stored = repository.settings.first()
            contentState.update {
                it.copy(
                    preferredSpeed = stored.audioPlaybackSpeed.coerceIn(
                        AudioPlaybackController.MIN_SPEED,
                        AudioPlaybackController.MAX_SPEED,
                    ),
                    audioEqualizerEnabled = stored.audioEqualizerEnabled,
                    audioEqualizerBands = decodeAudioEqualizerBands(stored.audioEqualizerBands),
                )
            }
        }
    }

    fun reload() = loadContent(forceRefresh = true)

    companion object {
        internal const val TRACK_QUALITY_PREFIX: String = "track:"
        val AUDIO_SPEED_PRESETS: List<Float> = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f, 2.0f)
        val AUDIO_SLEEP_TIMER_PRESETS_MINUTES: List<Int> = listOf(15, 30, 45, 60, 90)
        val AUDIO_SEEK_STEP_PRESETS_SECONDS: List<Int> = listOf(10, 15, 30)

        internal fun resolveAudioResumeTarget(
            saved: WatchProgress?,
            streams: List<VideoStream>,
        ): AudioResumeTarget? {
            if (saved == null || streams.isEmpty() || !CompletionPolicy.isWatchResumable(saved)) return null
            val path = saved.title.substringAfter('\n', "").trim()
            val track = if (path.isNotEmpty()) {
                // Match the recorder's full display label, including the folder. Ambiguous labels cannot prove identity.
                streams.indices.singleOrNull { index ->
                    streams[index].label.trim().lineSequence().joinToString(" ").take(240).trimEnd() == path
                }
            } else {
                val marker = saved.quality ?: "${TRACK_QUALITY_PREFIX}0"
                marker.takeIf { it.startsWith(TRACK_QUALITY_PREFIX) }?.removePrefix(TRACK_QUALITY_PREFIX)
                    ?.toIntOrNull()?.takeIf { it in streams.indices }
            } ?: return null
            return AudioResumeTarget(track, saved.positionMs.coerceAtLeast(0L)).takeIf { track > 0 || it.positionMs > 0L }
        }

        fun createKey(route: RavenRoute.AudioWork): String =
            "audio_work_${route.siteId}_${route.mediaId}"
    }
}
