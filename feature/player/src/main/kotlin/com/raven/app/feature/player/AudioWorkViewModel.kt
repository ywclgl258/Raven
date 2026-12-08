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
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.Job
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
    internal val favoriteRepository: FavoriteRepository? = null,
    internal val shelfRepository: ShelfRepository? = null,
    internal val historyRepository: HistoryRepository? = null,
    internal val privateLibrary: PrivateLibraryAccess? = null,
    internal val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    internal val preferencesRepository: PreferencesRepository? = null,
    internal val clockMs: () -> Long = System::currentTimeMillis,
    internal val queueStore: PlaybackQueueStore? = null,
    internal val downloadCoordinatorProvider: (() -> com.raven.app.core.media.download.DownloadCoordinator)? = null,
) : ViewModel() {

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
        favoriteRepository = favoriteRepository,
        shelfRepository = shelfRepository,
        historyRepository = historyRepository,
        privateLibrary = privateLibrary,
        mediaTagCacheRepository = mediaTagCacheRepository,
        preferencesRepository = preferencesRepository,
        downloadCoordinatorProvider = downloadCoordinator?.let { { it } },
    )

    internal val siteId: SiteId = SiteId.of(route.siteId)

    val queue = queueStore?.currentSession?.map { session ->
        session?.takeIf { it.token == route.queueToken && it.currentItem?.id == route.mediaId && it.currentItem?.siteId == siteId }
    } ?: flowOf(null)

    internal val contentState = MutableStateFlow(AudioWorkUiState(route = route))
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
            val streams = content.detail?.streams.orEmpty()
            val labels = if (streams.isEmpty() && content.matchesPlayback(runtime.playback)) {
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
                sleepTimer = runtime.sleepTimer,
                isFavorite = personal.isFavorite,
                shelves = personal.shelves,
                containingShelfIds = personal.containingShelfIds,
                tracks = playlist.tracks,
                trackFolders = playlist.folders,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), contentState.value)

    init {
        loadContent()
    }

    fun reload() {
        contentState.update { it.copy(isLoading = true, loadError = null) }
        loadContent()
    }

    companion object {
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
