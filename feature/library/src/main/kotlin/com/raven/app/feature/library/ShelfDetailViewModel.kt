package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ShelfDetailViewModel(
    private val target: ShelfDetailTarget,
    private val shelfRepository: ShelfRepository,
    historyRepository: HistoryRepository,
    private val downloadGateway: LibraryDownloadGateway,
    playbackQueueStore: PlaybackQueueStore,
    siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val initialSort = when (target) {
        is ShelfDetailTarget.Custom -> ShelfViewSort.MANUAL
        is ShelfDetailTarget.Smart -> ShelfViewSort.NEWEST
    }
    private val filterState = MutableStateFlow(ShelfDetailFilterState(viewSort = initialSort))
    private val ephemeralState = MutableStateFlow(ShelfEphemeralState())
    private val allSiteOptions = siteRegistry.buildSiteFilterOptions(
        presentSiteIds = emptyList(),
        includeAllRegistered = true,
    )
    private val projection = ShelfDetailStateProjection(target, siteRegistry, allSiteOptions, clockMs)
    internal val visibility = privateLibrary?.observe() ?: flowOf(null)
    internal fun currentVisibility() = privateLibrary?.snapshot()

    private val sourcePayloadFlow = shelfRepository.observeShelfDetail(target, clockMs)

    private val auxFlow = combine(
        historyRepository.observeAllWatchProgress(),
        historyRepository.observeAllReadingProgress(),
        downloadGateway.downloads,
        downloadGateway.batchProgress,
    ) { watches, readings, downloads, batch ->
        ShelfAuxState(watches, readings, readings.latestReadingByWork(), downloads, batch)
    }
    private val initialState = ShelfDetailUiState(
        isSmartShelf = target is ShelfDetailTarget.Smart,
        filterState = ShelfDetailFilterState(viewSort = initialSort),
        allSiteOptions = if (privateLibrary == null) allSiteOptions else emptyList(),
    )
    private var policySeen = false; private var lastPolicy: PrivateLibraryVisibility? = null

    // Latest projection inputs, reused to trim selections exactly like the projection does.
    @Volatile private var latestSource: ShelfSourcePayload? = null
    @Volatile private var latestAux: ShelfAuxState? = null
    private val batchSubmitInFlight = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ShelfDetailUiState> = visibility.flatMapLatest { policy ->
        // Seed the empty state only on the first collection or an actual visibility change.
        val policyChanged = !policySeen || policy != lastPolicy
        policySeen = true; lastPolicy = policy
        val content = combine(sourcePayloadFlow, auxFlow, filterState, ephemeralState) { source, aux, filters, ephemeral ->
            latestSource = source
            latestAux = aux
            projection.buildUiState(source, aux, filters, ephemeral, policy)
        }
        if (policyChanged) content.onStart { emit(initialState.copy(visibility = policy)) } else content
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = initialState,
    )

    private val offlineActions = ShelfDetailOfflineActions(
        viewModelScope, dispatchers, target.id, downloadGateway, playbackQueueStore, uiState, ephemeralState,
    )

    // Search and view sorting leave the manual shelf order intact.
    fun updateSearchQuery(query: String) = updateFilters { it.copy(searchQuery = query) }

    fun selectCompletionFilter(filter: ShelfCompletionFilter) = updateFilters { it.copy(completionFilter = filter) }

    fun selectMediaKindFilter(kind: MediaKind?) = updateFilters { it.copy(mediaKindFilter = kind) }

    fun selectSiteFilter(siteId: SiteId?) = updateFilters { it.copy(siteIdFilter = siteId) }

    fun selectAddedWindow(window: ShelfAddedWindow) = updateFilters { it.copy(addedWindow = window) }

    fun selectViewSort(sort: ShelfViewSort) = updateFilters { it.copy(viewSort = sort) }

    fun resetFilters() = updateFilters { ShelfDetailFilterState(viewSort = it.viewSort) }

    /**
     * Applies a filter change and trims the selected keys to the entries that remain visible, so the
     * toolbar count always equals the batch target and clearing a filter cannot resurrect hidden rows.
     */
    private fun updateFilters(transform: (ShelfDetailFilterState) -> ShelfDetailFilterState) {
        filterState.update(transform)
        val pruned = prunedSelectionKeys(
            projection, filterState.value, ephemeralState.value, latestSource, latestAux, lastPolicy,
        ) ?: return
        ephemeralState.update { it.copy(selectedKeys = pruned) }
    }

    fun moveItemUp(siteId: SiteId, mediaId: String) = moveItemBy(siteId, mediaId, delta = -1)

    fun moveItemDown(siteId: SiteId, mediaId: String) = moveItemBy(siteId, mediaId, delta = 1)

    private fun moveItemBy(siteId: SiteId, mediaId: String, delta: Int) {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        viewModelScope.launch(dispatchers.io) {
            shelfRepository.moveItem(customTarget.shelfId, siteId, mediaId, delta)
        }
    }

    fun toggleItemCompleted(entry: ShelfEntryUi) {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        val nextCompleted = !entry.completed
        viewModelScope.launch(dispatchers.io) {
            shelfRepository.setItemCompleted(
                shelfId = customTarget.shelfId,
                siteId = entry.siteId,
                mediaId = entry.mediaId,
                completed = nextCompleted,
            )
        }
    }

    fun removeItem(siteId: SiteId, mediaId: String) {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        viewModelScope.launch(dispatchers.io) {
            shelfRepository.removeItem(customTarget.shelfId, siteId, mediaId)
            ephemeralState.update { it.copy(message = "已从片单中移出") }
        }
    }

    fun toggleSelectionMode(enabled: Boolean = !ephemeralState.value.selectionMode) {
        if (target !is ShelfDetailTarget.Custom) return
        ephemeralState.update {
            it.copy(selectionMode = enabled, selectedKeys = if (enabled) it.selectedKeys else emptySet())
        }
    }

    fun toggleSelectEntry(entry: ShelfEntryUi) {
        if (target !is ShelfDetailTarget.Custom) return
        ephemeralState.update { current ->
            val key = entry.compositeKey
            val next = if (key in current.selectedKeys) current.selectedKeys - key else current.selectedKeys + key
            current.copy(selectionMode = true, selectedKeys = next)
        }
    }

    fun selectAllVisible() {
        if (target !is ShelfDetailTarget.Custom) return
        val visible = uiState.value.visibleEntries.mapTo(linkedSetOf()) { it.compositeKey }
        ephemeralState.update { it.copy(selectionMode = true, selectedKeys = visible) }
    }

    fun clearSelection() {
        ephemeralState.update { it.copy(selectionMode = false, selectedKeys = emptySet()) }
    }

    fun removeSelected() {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        val selected = uiState.value.selectedEntriesForBatch()
        if (selected.isEmpty() || !batchSubmitInFlight.compareAndSet(expect = false, update = true)) return
        val job = viewModelScope.launch(dispatchers.io) {
            val removed = selected.count { entry ->
                libraryActionResult { shelfRepository.removeItem(customTarget.shelfId, entry.siteId, entry.mediaId) }.isSuccess
            }
            ephemeralState.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = if (removed > 0) "已从片单中移出 $removed 项作品" else "移出片单失败，请重试",
                )
            }
        }
        job.invokeOnCompletion { batchSubmitInFlight.value = false }
    }

    fun markSelectedCompleted(completed: Boolean) {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        val selected = uiState.value.selectedEntriesForBatch()
        if (selected.isEmpty() || !batchSubmitInFlight.compareAndSet(expect = false, update = true)) return
        val job = viewModelScope.launch(dispatchers.io) {
            val updated = selected.count { entry ->
                libraryActionResult {
                    shelfRepository.setItemCompleted(
                        shelfId = customTarget.shelfId,
                        siteId = entry.siteId,
                        mediaId = entry.mediaId,
                        completed = completed,
                    )
                }.isSuccess
            }
            ephemeralState.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = if (updated > 0) {
                        if (completed) "已将 $updated 项标为已看" else "已将 $updated 项标为未看"
                    } else {
                        "批量更新状态失败，请重试"
                    },
                )
            }
        }
        job.invokeOnCompletion { batchSubmitInFlight.value = false }
    }

    fun updateCustomShelfMetadata(
        name: String,
        note: String,
        isPinned: Boolean,
        coverCompositeKey: String?,
        clearCover: Boolean,
    ) {
        val customTarget = target as? ShelfDetailTarget.Custom ?: return
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                val renameArg = if (customTarget.shelfId == Shelf.WATCH_LATER_ID) null else name
                shelfRepository.updateShelf(
                    shelfId = customTarget.shelfId,
                    name = renameArg,
                    note = note,
                    isPinned = isPinned,
                    coverCompositeKey = coverCompositeKey,
                    clearCover = clearCover,
                )
            }.onSuccess {
                ephemeralState.update { it.copy(message = "已保存片单设置") }
            }.onFailure { error ->
                ephemeralState.update { it.copy(message = error.message ?: "保存片单设置失败") }
            }
        }
    }

    fun updateSmartShelfMetadata(
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec = SmartShelfFilterSpec(),
    ) {
        val smartTarget = target as? ShelfDetailTarget.Smart ?: return
        val existingCreatedAt = uiState.value.smartShelf?.createdAt ?: clockMs()
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                shelfRepository.saveSmartShelf(
                    SmartShelf(
                        id = smartTarget.smartShelfId,
                        name = name,
                        rule = rule,
                        mediaKindFilter = mediaKindFilter,
                        siteIdFilter = siteIdFilter,
                        isPinned = isPinned,
                        filterSpec = filterSpec,
                        createdAt = existingCreatedAt,
                    ),
                )
            }.onSuccess {
                ephemeralState.update { it.copy(message = "已更新智能片单配置") }
            }.onFailure { error ->
                ephemeralState.update { it.copy(message = error.message ?: "更新智能片单失败") }
            }
        }
    }

    fun deleteCurrentShelf() {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                when (target) {
                    is ShelfDetailTarget.Custom -> shelfRepository.deleteShelf(target.shelfId)
                    is ShelfDetailTarget.Smart -> shelfRepository.deleteSmartShelf(target.smartShelfId)
                }
            }.onSuccess {
                ephemeralState.update { it.copy(deleted = true) }
            }.onFailure { error ->
                ephemeralState.update { it.copy(message = error.message ?: "删除失败") }
            }
        }
    }

    fun startSequentialOnline(includeCompleted: Boolean = false) = offlineActions.startSequentialOnline(includeCompleted)

    fun startSequentialOffline(includeCompleted: Boolean = false) = offlineActions.startSequentialOffline(includeCompleted)

    fun consumeLaunchEvent(queueToken: String) = offlineActions.consumeLaunchEvent(queueToken)

    internal suspend fun deliverLaunch(event: ShelfQueueLaunchEvent, navigator: LibraryNavigator) {
        val policy = currentVisibility()
        if (privateLibrary != null && (policy?.allowsShelf(target.id) != true ||
                !policy.allowsMedia(event.firstItem.siteId, event.firstItem.id))) return
        offlineActions.deliverLaunch(event, navigator)
    }

    fun enqueueMissingDownloads() = offlineActions.enqueueMissingDownloads()

    fun cancelBatchDownload() {
        downloadGateway.cancelBatch()
    }

    fun clearMessage() {
        ephemeralState.update { it.copy(message = null) }
    }
}

/**
 * Single source of truth for batch work: the floating toolbar count reads this list, so the
 * displayed selection can never drift from what "移出"/"标记已看" will touch.
 */
internal fun ShelfDetailUiState.selectedEntriesForBatch(): List<ShelfEntryUi> =
    visibleEntries.filter { it.compositeKey in selectedKeys }

/**
 * Returns the selection trimmed to the entries still visible under [filters], or null when nothing
 * changes. Reuses the projection so trimming can never drift from what the list actually shows.
 */
private fun prunedSelectionKeys(
    projection: ShelfDetailStateProjection,
    filters: ShelfDetailFilterState,
    ephemeral: ShelfEphemeralState,
    source: ShelfSourcePayload?,
    aux: ShelfAuxState?,
    policy: PrivateLibraryVisibility?,
): Set<String>? {
    if (ephemeral.selectedKeys.isEmpty() || source == null || aux == null) return null
    val visibleKeys = projection
        .buildUiState(source, aux, filters, ephemeral, policy)
        .visibleEntries
        .mapTo(HashSet()) { it.compositeKey }
    return if (ephemeral.selectedKeys.all { it in visibleKeys }) {
        null
    } else {
        ephemeral.selectedKeys.filterTo(LinkedHashSet()) { it in visibleKeys }
    }
}
