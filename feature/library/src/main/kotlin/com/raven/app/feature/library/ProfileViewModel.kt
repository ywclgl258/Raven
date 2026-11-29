package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Unified unfinished watch/reading activity item displayed on the Profile hub.
 */
data class ProfileContinueItem(
    val siteId: SiteId,
    val siteLabel: String,
    val workId: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val progressFraction: Float,
    val resumeLabel: String,
    val updatedAt: Long,
    val resumePage: Int = 1,
    val mediaItem: MediaItem,
    val chapterTitle: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$workId"
}

enum class ProfileHeroSource {
    CONTINUE_ACTIVITY,
    WATCH_LATER_FALLBACK,
}

/**
 * Hero Feature Card model for [ProfileScreen]: prioritizes the newest unfinished work matching the
 * active [LibraryMediaFilter], automatically skipping completed works and falling back to Watch Later.
 */
data class ProfileHeroItem(
    val source: ProfileHeroSource,
    val siteId: SiteId,
    val siteLabel: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val progressFraction: Float?,
    val statusBadge: String,
    val resumeCaption: String,
    val ctaLabel: String,
    val resumePage: Int = 1,
    val mediaItem: MediaItem,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

data class ProfileUiState(
    val isLoading: Boolean = false,
    val selectedFilter: LibraryMediaFilter = LibraryMediaFilter.ALL,
    val activeSite: SiteDescriptor? = null,
    val activeSiteSupportsAccount: Boolean = false,
    val isIncognito: Boolean = false,
    val heroItem: ProfileHeroItem? = null,
    val continueItems: List<ProfileContinueItem> = emptyList(),
    val watchLaterItems: List<ShelfItem> = emptyList(),
    val savedSearches: List<SavedSearch> = emptyList(),
    val unfinishedSmartShelfId: String? = null,
    val unreadInboxCount: Int = 0,
    val activeDownloadCount: Int = 0,
    val completedDownloadCount: Int = 0,
    val pausedDownloadCount: Int = 0,
    val attentionDownloadCount: Int = 0,
    val totalDownloadCount: Int = 0,
    val totalHistoryCount: Int = 0,
    val totalFavoriteCount: Int = 0,
    val imageFavoriteCount: Int = 0,
    val tagSubscriptionCount: Int = 0,
    val localContentCount: Int = 0,
    val siteLabels: Map<SiteId, String> = emptyMap(),
) {
    val hasAnyContent: Boolean
        get() = heroItem != null || continueItems.isNotEmpty() || watchLaterItems.isNotEmpty() || savedSearches.isNotEmpty()

    /**
     * Surfaces attention states first (failed/cancelled), then paused, active transfer, and completed
     * so the hub never hides a failed or stalled download behind a green completion count.
     */
    val downloadSummary: String
        get() {
            val segments = buildList {
                if (attentionDownloadCount > 0) add("$attentionDownloadCount 项需处理")
                if (pausedDownloadCount > 0) add("$pausedDownloadCount 项已暂停")
                if (activeDownloadCount > 0) add("$activeDownloadCount 项进行中")
                if (completedDownloadCount > 0) add("$completedDownloadCount 项已完成")
            }
            return segments.joinToString(" · ").ifEmpty {
                if (totalDownloadCount > 0) "$totalDownloadCount 项" else "暂无下载"
            }
        }
}

private data class ProfileActivitySnapshot(
    val watches: List<WatchProgress>,
    val readings: List<ReadingProgress>,
    val watchLater: List<ShelfItem>,
)

private data class ProfileStatsSnapshot(
    val savedSearches: List<SavedSearch>,
    val unreadInboxCount: Int,
    val activeDownloadCount: Int,
    val completedDownloadCount: Int,
    val pausedDownloadCount: Int,
    val attentionDownloadCount: Int,
    val totalDownloadCount: Int,
    val favoriteCount: Int,
)

private data class ProfileContentSnapshot(
    val tagSubscriptionCount: Int,
    val imageFavoriteCount: Int,
    val localContentCount: Int,
    val unfinishedSmartShelfId: String?,
)

class ProfileViewModel(
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val favoriteRepository: FavoriteRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val localLibraryImporter: LocalLibraryImporter,
    private val downloadGateway: LibraryDownloadGateway,
    private val preferencesRepository: PreferencesRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(LibraryMediaFilter.ALL)

    private val activityFlow = combine(
        historyRepository.observeAllWatchProgress(),
        historyRepository.observeReadingHistory(),
        shelfRepository.observeShelfItems(Shelf.WATCH_LATER_ID),
    ) { watches, readings, watchLater ->
        ProfileActivitySnapshot(
            watches = watches,
            readings = readings,
            watchLater = watchLater,
        )
    }

    private val statsFlow = combine(
        subscriptionRepository.observeSavedSearches(),
        subscriptionRepository.observeUnreadCount(),
        downloadGateway.downloads,
        favoriteRepository.observeMediaFavorites(),
    ) { savedSearches, unreadCount, downloads, favorites ->
        ProfileStatsSnapshot(
            savedSearches = savedSearches,
            unreadInboxCount = unreadCount,
            activeDownloadCount = downloads.count { it.status.isActiveTransfer() },
            completedDownloadCount = downloads.count { it.status == DownloadStatus.COMPLETED },
            pausedDownloadCount = downloads.count { it.status == DownloadStatus.PAUSED },
            attentionDownloadCount = downloads.count { it.status.needsAttention() },
            totalDownloadCount = downloads.size,
            favoriteCount = favorites.size,
        )
    }

    private val contentFlow = combine(
        subscriptionRepository.observeAllSubscriptions(),
        bookmarkRepository.observeImageFavorites(),
        localLibraryImporter.books.filterLibraryMedia(privateLibrary, { SiteId.LOCAL }, { it.id }),
        shelfRepository.observeSmartShelves(),
    ) { subscriptions, imageFavorites, localBooks, smartShelves ->
        ProfileContentSnapshot(
            tagSubscriptionCount = subscriptions.size,
            imageFavoriteCount = imageFavorites.size,
            localContentCount = localBooks.size,
            unfinishedSmartShelfId = smartShelves
                .asSequence()
                .filter { it.rule == SmartShelfRule.UNFINISHED }
                .sortedWith(compareByDescending<SmartShelf> { it.isPinned }.thenByDescending { it.createdAt })
                .firstOrNull()
                ?.id,
        )
    }

    val uiState: StateFlow<ProfileUiState> = combine(
        selectedFilter,
        activityFlow,
        statsFlow,
        contentFlow,
        preferencesRepository.settings,
    ) { filter, activity, stats, content, settings ->
        buildUiState(
            filter = filter,
            activity = activity,
            stats = stats,
            content = content,
            activeSiteId = settings.activeSiteId,
            isIncognito = settings.incognitoMode,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ProfileUiState(isLoading = true),
    )

    fun selectFilter(filter: LibraryMediaFilter) {
        selectedFilter.value = filter
    }

    fun removeFromWatchLater(siteId: SiteId, mediaId: String) {
        viewModelScope.launch(dispatchers.io) {
            shelfRepository.removeItem(Shelf.WATCH_LATER_ID, siteId, mediaId)
        }
    }

    fun deleteSavedSearch(id: String) {
        viewModelScope.launch(dispatchers.io) {
            subscriptionRepository.deleteSavedSearch(id)
        }
    }

    private fun buildUiState(
        filter: LibraryMediaFilter,
        activity: ProfileActivitySnapshot,
        stats: ProfileStatsSnapshot,
        content: ProfileContentSnapshot,
        activeSiteId: SiteId,
        isIncognito: Boolean,
    ): ProfileUiState {
        val kindFilter = filter.mediaKind

        val unfinishedWatches = activity.watches
            .asSequence()
            .filter { CompletionPolicy.isWatchStarted(it) && !CompletionPolicy.isWatchCompleted(it) }
            .map { watch ->
                ProfileContinueItem(
                    siteId = watch.siteId,
                    siteLabel = siteRegistry.displayNameFor(watch.siteId),
                    workId = watch.mediaId,
                    mediaId = watch.mediaId,
                    url = watch.url,
                    kind = MediaKind.VIDEO,
                    title = watch.title,
                    coverUrl = watch.coverUrl,
                    progressFraction = watch.progressFraction,
                    resumeLabel = watch.resumeCaption(),
                    updatedAt = watch.updatedAt,
                    resumePage = 1,
                    mediaItem = watch.toMediaItem(),
                )
            }

        val unfinishedReadings = activity.readings
            .asSequence()
            .filter { CompletionPolicy.isReadingStarted(it) && (it.isSerialWork || !CompletionPolicy.isReadingCompleted(it)) }
            .map { reading ->
                ProfileContinueItem(
                    siteId = reading.siteId,
                    siteLabel = siteRegistry.displayNameFor(reading.siteId),
                    workId = reading.workId,
                    mediaId = reading.mediaId,
                    url = reading.url,
                    kind = reading.kind,
                    title = reading.workTitle,
                    coverUrl = reading.coverUrl,
                    progressFraction = reading.progressFraction,
                    resumeLabel = reading.workResumeCaption(),
                    updatedAt = reading.updatedAt,
                    resumePage = reading.currentPage.coerceAtLeast(1),
                    mediaItem = reading.toMediaItem().copy(title = reading.workTitle),
                    chapterTitle = reading.chapterCaption(),
                )
            }

        val allContinue = (unfinishedWatches + unfinishedReadings)
            .sortedByDescending { it.updatedAt }
            .filter { kindFilter == null || it.kind == kindFilter }
            .toList()

        val filteredWatchLater = activity.watchLater
            .filter { kindFilter == null || it.kind == kindFilter }

        val heroItem = resolveHeroItem(
            continueItems = allContinue,
            watchLaterItems = filteredWatchLater,
        )

        val siteLabels = buildMap {
            allContinue.forEach { put(it.siteId, it.siteLabel) }
            filteredWatchLater.forEach { put(it.siteId, siteRegistry.displayNameFor(it.siteId)) }
            stats.savedSearches.forEach { search ->
                search.siteIds.forEach { id -> put(id, siteRegistry.displayNameFor(id)) }
            }
        }

        val activePlugin = siteRegistry.get(activeSiteId)
        val activeSiteSupportsAccount = activePlugin != null &&
            (activePlugin.authProvider.mode != AuthMode.None || activePlugin.authProvider.requiresAuthGate)

        return ProfileUiState(
            isLoading = false,
            selectedFilter = filter,
            activeSite = activePlugin?.descriptor,
            activeSiteSupportsAccount = activeSiteSupportsAccount,
            isIncognito = isIncognito,
            heroItem = heroItem,
            continueItems = allContinue,
            watchLaterItems = filteredWatchLater,
            savedSearches = stats.savedSearches,
            unfinishedSmartShelfId = content.unfinishedSmartShelfId,
            unreadInboxCount = stats.unreadInboxCount,
            activeDownloadCount = stats.activeDownloadCount,
            completedDownloadCount = stats.completedDownloadCount,
            pausedDownloadCount = stats.pausedDownloadCount,
            attentionDownloadCount = stats.attentionDownloadCount,
            totalDownloadCount = stats.totalDownloadCount,
            totalHistoryCount = activity.watches.size + activity.readings.size,
            totalFavoriteCount = stats.favoriteCount,
            imageFavoriteCount = content.imageFavoriteCount,
            tagSubscriptionCount = content.tagSubscriptionCount,
            localContentCount = content.localContentCount,
            siteLabels = siteLabels,
        )
    }

    private fun resolveHeroItem(
        continueItems: List<ProfileContinueItem>,
        watchLaterItems: List<ShelfItem>,
    ): ProfileHeroItem? {
        val topContinue = continueItems.firstOrNull()
        if (topContinue != null) {
            return ProfileHeroItem(
                source = ProfileHeroSource.CONTINUE_ACTIVITY,
                siteId = topContinue.siteId,
                siteLabel = topContinue.siteLabel,
                mediaId = topContinue.mediaId,
                url = topContinue.url,
                kind = topContinue.kind,
                title = topContinue.title,
                coverUrl = topContinue.coverUrl,
                progressFraction = topContinue.progressFraction.takeIf { it > 0f },
                statusBadge = if (topContinue.kind.isVideo) "继续观看" else "继续阅读",
                resumeCaption = "${topContinue.siteLabel} · ${topContinue.resumeLabel}",
                ctaLabel = if (topContinue.kind.isVideo) "继续观看" else "继续阅读",
                resumePage = topContinue.resumePage,
                mediaItem = topContinue.mediaItem,
            )
        }

        val fallback = watchLaterItems.firstOrNull { !it.completed } ?: watchLaterItems.firstOrNull()
        if (fallback != null) {
            val siteLabel = siteRegistry.displayNameFor(fallback.siteId)
            return ProfileHeroItem(
                source = ProfileHeroSource.WATCH_LATER_FALLBACK,
                siteId = fallback.siteId,
                siteLabel = siteLabel,
                mediaId = fallback.mediaId,
                url = fallback.url,
                kind = fallback.kind,
                title = fallback.title,
                coverUrl = fallback.coverUrl,
                progressFraction = null,
                statusBadge = "稍后看推荐",
                resumeCaption = "$siteLabel · ${fallback.kind.displayLabel()}",
                ctaLabel = if (fallback.kind.isVideo) "开始观看" else "开始阅读",
                resumePage = 1,
                mediaItem = fallback.toMediaItem(),
            )
        }

        return null
    }
}
