package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.media.reader.OfflineUpscaleProgress
import com.raven.app.core.media.reader.OfflineUpscaleService
import com.raven.app.core.media.reader.UpscaleTarget
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lightweight top-bar projection isolated from per-byte download progress updates. */
data class DownloadsTopBarSummary(
    val isSyncingDisk: Boolean = false,
    val selectionMode: Boolean = false,
    val hasItems: Boolean = false,
)

class DownloadsViewModel(
    internal val downloadGateway: LibraryDownloadGateway,
    siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
    private val tagOverrideRepository: MediaTagOverrideRepository,
    private val authorOverrideRepository: MediaAuthorOverrideRepository,
    internal val preferencesRepository: PreferencesRepository,
    internal val offlineUpscale: OfflineUpscaleService? = null,
    tagDictionary: TagDictionary = TagDictionary.default,
    initialSiteId: SiteId? = null,
) : ViewModel() {
    internal val controls = MutableStateFlow(DownloadsControls(siteFilter = initialSiteId))
    internal val feedback = LibraryActionFeedback(viewModelScope)
    internal val actionFeedback = feedback.messages

    internal val integrityActions = DownloadsIntegrityActions(viewModelScope, dispatchers, downloadGateway, controls, feedback)
    internal val transferActions = DownloadsTransferActions(viewModelScope, dispatchers, downloadGateway, controls, feedback)
    internal val metadataActions = DownloadsMetadataActions(
        viewModelScope, dispatchers, mediaTagCacheRepository, tagOverrideRepository, authorOverrideRepository, feedback,
    )
    internal val metadataEditor = metadataActions.state
    private val availableSpaceBytes = MutableStateFlow<Long?>(null)
    private val stableDownloads = downloadGateway.downloads
        .map { items -> items.map { it.withoutLiveProgress() } }
        .distinctUntilChanged()
        .onEach { refreshAvailableSpace() }

    private val liveProgress = downloadGateway.downloads
        .map { items -> items.associate { it.id to it.toProgressSnapshot() } }
        .distinctUntilChanged()
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyMap())

    private val sources = combine(
        stableDownloads,
        downloadGateway.networkPolicy,
        downloadGateway.batchProgress,
        controls,
    ) { downloads, policy, batchProgress, ctrl ->
        DownloadsSources(downloads, policy, batchProgress, ctrl)
    }

    private val baseState: StateFlow<DownloadsUiState> = combine(
        sources,
        mediaTagCacheRepository.observeAllTags(),
        tagOverrideRepository.observeAll(),
        preferencesRepository.settings,
    ) { source, cachedTags, tagOverrides, settings ->
        source.toUiState(cachedTags + tagOverrides, settings, tagDictionary, siteRegistry)
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DownloadsUiState(isLoading = true),
    )

    /** Lightweight top-bar summary derived from structural [baseState], isolated from live transfer progress. */
    val topBarSummary: StateFlow<DownloadsTopBarSummary> = baseState
        .map { state ->
            DownloadsTopBarSummary(
                isSyncingDisk = state.isSyncingDisk,
                selectionMode = state.selectionMode,
                hasItems = state.items.isNotEmpty(),
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DownloadsTopBarSummary(),
        )

    /** Structural list state plus a cheap per-item progress overlay; see [withLiveProgress]. */
    val uiState: StateFlow<DownloadsUiState> = combine(
        baseState,
        liveProgress,
        offlineUpscale?.progress ?: MutableStateFlow(OfflineUpscaleProgress()),
        availableSpaceBytes,
    ) { base, progress, upscale, availBytes ->
        base.withLiveProgress(progress).copy(
            upscaleProgress = upscale,
            availableStorageBytes = availBytes,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DownloadsUiState(isLoading = true),
    )

    init {
        refreshAvailableSpace()
    }

    fun refreshAvailableSpace() {
        viewModelScope.launch {
            val bytes = withContext(dispatchers.io) { downloadGateway.availableDownloadSpaceBytes() }
            if (bytes != null) availableSpaceBytes.value = bytes
        }
    }

    internal val batchActions = DownloadsBatchActions(
        viewModelScope, dispatchers, downloadGateway, siteRegistry, controls, uiState, feedback,
    )
    internal val groupActions = DownloadsGroupActions(viewModelScope, dispatchers, downloadGateway, controls, uiState, feedback)

    internal fun persistLayout(action: suspend () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { action() }.onFailure { error ->
                feedback.show("当前页面已生效，但保存排列偏好失败：${error.message ?: "未知错误"}")
            }
        }
    }

}
