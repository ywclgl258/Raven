package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

enum class LibraryHubTab(val label: String) {
    FAVORITES("收藏"),
    SHELVES("片单"),
    DOWNLOADS("离线下载"),
    LOCAL("本地导入"),
    IMAGE_FAVORITES("单图收藏"),
}

data class SmartShelfSummary(
    val smartShelf: SmartShelf,
    val matchCount: Int,
    val previewCoverUrls: List<String>,
    val siteLabel: String?,
)

data class ResolvedLinkPreview(
    val siteId: SiteId,
    val siteLabel: String,
    val kindLabel: String,
    val link: ResolvedLink,
)

data class LocalImportState(
    val isImporting: Boolean = false,
    val progressMessage: String? = null,
    val lastMessage: String? = null,
    val isError: Boolean = false,
    /** A failed or cancelled import can be retried with the same source. */
    val canRetry: Boolean = false,
)

data class LibraryHubUiState(
    val selectedTab: LibraryHubTab = LibraryHubTab.FAVORITES,
    val historyCount: Int = 0,
    val favoriteCount: Int = 0,
    val completedDownloadCount: Int = 0,
    val completedDownloadBytes: Long = 0L,
    val activeDownloadCount: Int = 0,
    val unreadInboxCount: Int = 0,
    val imageFavoriteCount: Int = 0,
    val subscriptionCount: Int = 0,
    val savedSearchCount: Int = 0,
    val watchLaterItems: List<ShelfItem> = emptyList(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val smartShelves: List<SmartShelfSummary> = emptyList(),
    val localBooks: List<LocalBook> = emptyList(),
    val localBookItems: Map<String, MediaItem> = emptyMap(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val allSiteOptions: List<SiteFilterOption> = emptyList(),
    val importState: LocalImportState = LocalImportState(),
    val showLibraryTutorial: Boolean = false,
    internal val visibility: PrivateLibraryVisibility? = null,
    val message: String? = null,
)

internal fun observeLibraryHubContent(
    shelfRepository: ShelfRepository,
    siteRegistry: SiteRegistry,
    clockMs: () -> Long,
    preferencesRepository: PreferencesRepository?,
    policy: PrivateLibraryVisibility?,
    allSiteOptions: List<SiteFilterOption>,
    importState: Flow<LocalImportState>,
    transientMessage: Flow<String?>,
): Flow<LibraryHubUiState> {
    val settingsFlow = preferencesRepository?.settings ?: flowOf(null)

    // Child tabs own their data streams. Only observe content rendered by the hub.
    val shelfDataFlow = combine(
        shelfRepository.observeShelfItems(Shelf.WATCH_LATER_ID),
        shelfRepository.observeShelvesWithSummary(),
        shelfRepository.observeSmartShelves(),
        shelfRepository.observeCatalog(),
    ) { watchLater, shelves, smartShelves, catalog ->
        LibraryShelfData(watchLater.sortedByDescending { it.addedAt }, shelves, smartShelves, catalog)
    }

    return combine(shelfDataFlow, importState, transientMessage, settingsFlow) {
        shelfData, importing, message, appSettings ->
        val now = clockMs()
        val visibleWatchLater = shelfData.watchLaterItems.filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
        val sortedShelves = shelfData.shelves.sortedWith(
            compareByDescending<ShelfWithSummary> { it.shelf.id == Shelf.WATCH_LATER_ID }
                .thenByDescending { it.shelf.isPinned }
                .thenByDescending { it.shelf.modifiedAt },
        )
        val smartSummaries = shelfData.smartShelves
            .sortedWith(compareByDescending<SmartShelf> { it.isPinned }.thenByDescending { it.createdAt })
            .map { smartShelf ->
                val entries = SmartShelfEvaluator.evaluate(smartShelf, shelfData.catalog, now = now)
                    .filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
                SmartShelfSummary(
                    smartShelf = smartShelf,
                    matchCount = entries.size,
                    previewCoverUrls = entries.mapNotNull { it.coverUrl.takeIf(String::isNotBlank) }.take(3),
                    siteLabel = smartShelf.siteIdFilter?.let { siteRegistry.displayNameFor(it) },
                )
            }
        val siteLabels = buildMap {
            visibleWatchLater.forEach { put(it.siteId, siteRegistry.displayNameFor(it.siteId)) }
        }
        LibraryHubUiState(
            watchLaterItems = visibleWatchLater,
            visibility = policy,
            shelves = sortedShelves,
            smartShelves = smartSummaries,
            siteLabels = siteLabels,
            allSiteOptions = allSiteOptions.filter { policy?.allowsSite(it.siteId) != false },
            importState = importing,
            showLibraryTutorial = appSettings != null && !appSettings.hasSeenTutorial(FeatureTutorialIds.LIBRARY_HUB),
            message = message,
        )
    }
}

private data class LibraryShelfData(
    val watchLaterItems: List<ShelfItem>,
    val shelves: List<ShelfWithSummary>,
    val smartShelves: List<SmartShelf>,
    val catalog: List<SmartShelfEntry>,
)
