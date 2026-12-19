package com.raven.app.feature.library

import androidx.compose.foundation.layout.size
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope

data class HistoryEntryUi(
    val siteId: SiteId,
    val siteLabel: String,
    val workId: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val progressFraction: Float,
    val statusCaption: String,
    val updatedAt: Long,
    val completed: Boolean,
    val resumePage: Int,
    val mediaItem: MediaItem,
    val shelfMediaItem: MediaItem,
    val chapterTitle: String? = null,
    val seriesUrl: String? = null,
    val seriesId: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:${kind.name}:$workId"
}

data class HistoryUiState(
    /** True only until the first real snapshot arrives so the list can show a gated skeleton. */
    val isLoading: Boolean = false,
    val searchQuery: String = "",
    val mediaFilter: LibraryMediaFilter = LibraryMediaFilter.ALL,
    val completionFilter: ShelfCompletionFilter = ShelfCompletionFilter.ALL,
    val siteFilter: SiteId? = null,
    val totalCount: Int = 0,
    val entries: List<HistoryEntryUi> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val message: String? = null,
    /** True while the just-deleted entry can still be restored from the undo snackbar. */
    val undoAvailable: Boolean = false,
    val undoToken: Long = 0L,
)

internal data class HistoryControls(
    val searchQuery: String = "",
    val mediaFilter: LibraryMediaFilter = LibraryMediaFilter.ALL,
    val completionFilter: ShelfCompletionFilter = ShelfCompletionFilter.ALL,
    val siteFilter: SiteId? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val message: String? = null,
    val pendingUndo: HistoryRemovalSnapshot? = null,
    val undoToken: Long = 0L,
)

internal fun observeHistory(
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    siteRegistry: SiteRegistry,
    controls: StateFlow<HistoryControls>,
    dispatchers: AppDispatchers,
    scope: CoroutineScope,
): StateFlow<HistoryUiState> = combine(
    historyRepository.observeAllWatchProgress(),
    historyRepository.observeReadingHistory(),
    shelfRepository.observeShelvesWithSummary(),
    controls,
) { watches, readings, shelves, ctrl ->
    val merged = buildList {
        watches.forEach { w ->
            val resolvedKind = siteRegistry.resolveWatchMediaKind(w.siteId, w.quality)
            val watchMedia = w.toMediaItem().copy(kind = resolvedKind)
            add(
                HistoryEntryUi(
                    siteId = w.siteId,
                    siteLabel = siteRegistry.displayNameFor(w.siteId),
                    workId = w.mediaId,
                    mediaId = w.mediaId,
                    url = w.url,
                    kind = resolvedKind,
                    title = w.title,
                    coverUrl = w.coverUrl,
                    progressFraction = w.progressFraction,
                    statusCaption = w.resumeCaption(),
                    updatedAt = w.updatedAt,
                    completed = CompletionPolicy.isWatchCompleted(w),
                    resumePage = 1,
                    mediaItem = watchMedia,
                    shelfMediaItem = watchMedia,
                ),
            )
        }
        readings.forEach { r ->
            add(
                HistoryEntryUi(
                    siteId = r.siteId,
                    siteLabel = siteRegistry.displayNameFor(r.siteId),
                    workId = r.workId,
                    mediaId = r.mediaId,
                    url = r.url,
                    kind = r.kind,
                    title = r.workTitle,
                    coverUrl = r.coverUrl,
                    progressFraction = r.progressFraction,
                    statusCaption = r.workResumeCaption(),
                    updatedAt = r.updatedAt,
                    completed = r.isWorkCompleted(),
                    resumePage = r.currentPage.coerceAtLeast(1),
                    mediaItem = r.toMediaItem().copy(title = r.workTitle),
                    shelfMediaItem = r.toWorkMediaItem(),
                    chapterTitle = r.chapterCaption(),
                    seriesUrl = r.seriesUrl,
                    seriesId = r.seriesId,
                ),
            )
        }
    }.sortedByDescending { it.updatedAt }

    val query = ctrl.searchQuery.trim().lowercase()
    val filtered = merged.filter { entry ->
        val matchesQuery = query.isEmpty() ||
            entry.title.lowercase().contains(query) ||
            entry.siteLabel.lowercase().contains(query) ||
            entry.siteId.value.lowercase().contains(query)
        val matchesKind = ctrl.mediaFilter.mediaKind == null || entry.kind == ctrl.mediaFilter.mediaKind
        val matchesCompletion = when (ctrl.completionFilter) {
            ShelfCompletionFilter.ALL -> true
            ShelfCompletionFilter.UNCOMPLETED -> !entry.completed
            ShelfCompletionFilter.COMPLETED -> entry.completed
        }
        val matchesSite = ctrl.siteFilter == null || entry.siteId == ctrl.siteFilter
        matchesQuery && matchesKind && matchesCompletion && matchesSite
    }

    val validKeys = filtered.mapTo(mutableSetOf()) { it.compositeKey }
    HistoryUiState(
        searchQuery = ctrl.searchQuery,
        mediaFilter = ctrl.mediaFilter,
        completionFilter = ctrl.completionFilter,
        siteFilter = ctrl.siteFilter,
        totalCount = merged.size,
        entries = filtered,
        siteOptions = siteRegistry.buildSiteFilterOptions(merged.map { it.siteId }),
        shelves = shelves,
        selectionMode = ctrl.selectionMode,
        selectedKeys = ctrl.selectedKeys.intersect(validKeys),
        message = ctrl.message,
        undoAvailable = ctrl.pendingUndo != null,
        undoToken = ctrl.undoToken,
    )
}.flowOn(dispatchers.default).stateIn(
    scope = scope,
    started = SharingStarted.WhileSubscribed(5_000L),
    initialValue = HistoryUiState(isLoading = true),
)
