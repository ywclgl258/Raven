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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DownloadsViewModel(
    private val downloadGateway: LibraryDownloadGateway,
    siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
    private val tagOverrideRepository: MediaTagOverrideRepository,
    private val authorOverrideRepository: MediaAuthorOverrideRepository,
    private val preferencesRepository: PreferencesRepository,
    private val offlineUpscale: OfflineUpscaleService? = null,
    tagDictionary: TagDictionary = TagDictionary.default,
    initialSiteId: SiteId? = null,
) : ViewModel() {
    internal val controls = MutableStateFlow(DownloadsControls(siteFilter = initialSiteId))
    private val feedback = LibraryActionFeedback(viewModelScope)
    internal val actionFeedback = feedback.messages

    private val integrityActions = DownloadsIntegrityActions(viewModelScope, dispatchers, downloadGateway, controls, feedback)
    private val transferActions = DownloadsTransferActions(viewModelScope, dispatchers, downloadGateway, controls, feedback)
    private val metadataActions = DownloadsMetadataActions(
        viewModelScope, dispatchers, mediaTagCacheRepository, tagOverrideRepository, authorOverrideRepository, feedback,
    )
    internal val metadataEditor = metadataActions.state
    fun openMetadataEditor(item: DownloadItem) = metadataActions.open(item)
    fun saveMetadata(tags: String, author: String) = metadataActions.save(tags, author)
    fun dismissMetadataEditor() = metadataActions.dismiss()

    private val stableDownloads = downloadGateway.downloads
        .map { items -> items.map { it.withoutLiveProgress() } }
        .distinctUntilChanged()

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
        initialValue = DownloadsUiState(),
    )

    /** Structural list state plus a cheap per-item progress overlay; see [withLiveProgress]. */
    val uiState: StateFlow<DownloadsUiState> = combine(
        baseState,
        liveProgress,
        offlineUpscale?.progress ?: MutableStateFlow(OfflineUpscaleProgress()),
    ) { base, progress, upscale ->
        base.withLiveProgress(progress).copy(upscaleProgress = upscale)
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DownloadsUiState(),
    )

    private val batchActions = DownloadsBatchActions(
        viewModelScope, dispatchers, downloadGateway, siteRegistry, controls, uiState, feedback,
    )
    private val groupActions = DownloadsGroupActions(viewModelScope, dispatchers, downloadGateway, controls, uiState, feedback)

    fun selectTab(tab: DownloadStatusTab) {
        controls.update { it.copy(selectedTab = tab) }
    }

    fun toggleTagMatchAll() {
        val next = !(controls.value.tagMatchAll ?: uiState.value.tagMatchAll)
        controls.update { it.copy(tagMatchAll = next) }
        persistLayout { preferencesRepository.setDownloadTagMatchAll(next) }
    }

    fun selectSort(sort: DownloadSort) {
        controls.update { it.copy(sort = sort) }
        persistLayout { preferencesRepository.setDownloadSort(sort.name) }
    }

    fun selectGroupMode(mode: DownloadGroupMode) {
        controls.update { it.copy(groupMode = mode) }
        persistLayout { preferencesRepository.setDownloadGroupMode(mode.name) }
    }

    private fun persistLayout(action: suspend () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { action() }.onFailure { error ->
                feedback.show("当前页面已生效，但保存排列偏好失败：${error.message ?: "未知错误"}")
            }
        }
    }

    fun pauseAll() = batchActions.pauseAll()

    fun resumeAll() = batchActions.resumeAll()

    fun retryAllFailed() = batchActions.retryAllFailed()

    fun batchSetPinnedKeep(pinned: Boolean) = batchActions.batchSetPinnedKeep(pinned)

    fun batchDeleteSelected(includePinned: Boolean = false) = batchActions.batchDeleteSelected(includePinned)

    fun deleteCompletedDownloads(includePinned: Boolean = false) = batchActions.deleteCompletedDownloads(includePinned)

    fun cancelBatchEnqueue() {
        downloadGateway.cancelBatch()
    }

    fun batchSetGroup(groupName: String) = groupActions.batchSetGroup(groupName)

    fun setGroup(id: String, groupName: String) = groupActions.setGroup(id, groupName)

    fun createGroup(groupName: String, itemIds: Set<String>) = groupActions.createGroup(groupName, itemIds)

    fun renameGroup(oldName: String, newName: String) = groupActions.renameGroup(oldName, newName)

    fun clearGroup(groupName: String) = groupActions.clearGroup(groupName)

    fun syncFromDisk() = transferActions.syncFromDisk()

    fun pause(id: String) = transferActions.pause(id)

    fun resume(id: String) = transferActions.resume(id)

    fun retry(id: String) = transferActions.retry(id)

    fun movePriority(id: String, delta: Int) = transferActions.movePriority(id, delta)

    fun prioritize(id: String) = transferActions.prioritize(id)

    fun cancelQueued(item: DownloadItem) = transferActions.cancelQueued(item)

    fun togglePinnedKeep(item: DownloadItem) = transferActions.togglePinnedKeep(item)

    fun delete(item: DownloadItem) = transferActions.delete(item)

    fun inspectIntegrity(item: DownloadItem) = integrityActions.inspect(item)

    fun repairGallery(item: DownloadItem) = integrityActions.repair(item)

    fun dismissIntegritySheet() = integrityActions.dismiss()

    fun startUpscale(items: List<DownloadItem>) {
        val targets = items
            .filter { it.isUpscalableGallery() && it.status == DownloadStatus.COMPLETED }
            .map { UpscaleTarget(it.siteId, it.mediaId, it.url, it.title) }
        val service = offlineUpscale ?: return
        if (!service.start(targets)) {
            feedback.show(service.progress.value.message ?: "无法开始超分")
        }
    }

    fun cancelUpscale() = offlineUpscale?.cancel()
}
