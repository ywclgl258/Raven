package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.raven.app.core.database.repository.deleteSavedSearch

private data class ProfileActivitySnapshot(
    val watches: List<WatchProgress>,
    val readings: List<ReadingProgress>,
    val watchLater: List<ShelfItem>,
)

private data class ProfileMetaSnapshot(
    val unreadInboxCount: Int,
    val tagSubscriptionCount: Int,
    val unfinishedSmartShelfId: String?,
)

class ProfileViewModel(
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val favoriteRepository: FavoriteRepository? = null,
    private val bookmarkRepository: BookmarkRepository? = null,
    private val localLibraryImporter: LocalLibraryImporter? = null,
    private val downloadGateway: LibraryDownloadGateway? = null,
    private val preferencesRepository: PreferencesRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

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

    private val metaFlow = combine(
        subscriptionRepository.observeUnreadCount(),
        subscriptionRepository.observeAllSubscriptions(),
        shelfRepository.observeSmartShelves(),
    ) { unreadCount, subscriptions, smartShelves ->
        ProfileMetaSnapshot(
            unreadInboxCount = unreadCount,
            tagSubscriptionCount = subscriptions.size,
            unfinishedSmartShelfId = smartShelves
                .asSequence()
                .filter { it.rule == SmartShelfRule.UNFINISHED }
                .sortedWith(compareByDescending<SmartShelf> { it.isPinned }.thenByDescending { it.createdAt })
                .firstOrNull()
                ?.id,
        )
    }

    val uiState: StateFlow<ProfileUiState> = combine(
        activityFlow,
        metaFlow,
        preferencesRepository.settings,
    ) { activity, meta, settings ->
        buildUiState(
            activity = activity,
            meta = meta,
            activeSiteId = settings.activeSiteId,
            isIncognito = settings.incognitoMode,
            webDavLastSyncAt = settings.webDavLastSyncAt,
            webDavHasConflict = settings.webDavAutoSync.hasConflict,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ProfileUiState(isLoading = true),
    )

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
        activity: ProfileActivitySnapshot,
        meta: ProfileMetaSnapshot,
        activeSiteId: SiteId,
        isIncognito: Boolean,
        webDavLastSyncAt: Long,
        webDavHasConflict: Boolean,
    ): ProfileUiState {
        val unfinishedWatches = activity.watches
            .asSequence()
            .filter { CompletionPolicy.isWatchStarted(it) && !CompletionPolicy.isWatchCompleted(it) }
            .map { watch ->
                val resolvedKind = siteRegistry.resolveWatchMediaKind(watch.siteId, watch.quality)
                ProfileContinueItem(
                    siteId = watch.siteId,
                    siteLabel = siteRegistry.displayNameFor(watch.siteId),
                    workId = watch.mediaId,
                    mediaId = watch.mediaId,
                    url = watch.url,
                    kind = resolvedKind,
                    title = watch.title,
                    coverUrl = watch.coverUrl,
                    progressFraction = watch.progressFraction,
                    resumeLabel = watch.resumeCaption(),
                    updatedAt = watch.updatedAt,
                    resumePage = 1,
                    mediaItem = watch.toMediaItem().copy(kind = resolvedKind),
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
                    seriesUrl = reading.seriesUrl,
                    seriesId = reading.seriesId,
                )
            }

        val allContinue = (unfinishedWatches + unfinishedReadings)
            .sortedByDescending { it.updatedAt }
            .toList()

        val watchLaterItems = activity.watchLater

        val heroItem = siteRegistry.resolveProfileHeroItem(
            continueItems = allContinue,
            watchLaterItems = watchLaterItems,
        )
        val shelfContinueItems = if (heroItem?.source == ProfileHeroSource.CONTINUE_ACTIVITY) {
            allContinue.drop(1)
        } else {
            allContinue
        }

        val siteLabels = buildMap {
            allContinue.forEach { put(it.siteId, it.siteLabel) }
            watchLaterItems.forEach { put(it.siteId, siteRegistry.displayNameFor(it.siteId)) }
        }

        val activePlugin = siteRegistry.get(activeSiteId)
        val activeSiteSupportsAccount = activePlugin != null &&
            (activePlugin.authProvider.mode != AuthMode.None || activePlugin.authProvider.requiresAuthGate)

        return ProfileUiState(
            isLoading = false,
            activeSite = activePlugin?.descriptor,
            activeSiteSupportsAccount = activeSiteSupportsAccount,
            isIncognito = isIncognito,
            webDavLastSyncAt = webDavLastSyncAt,
            webDavHasConflict = webDavHasConflict,
            heroItem = heroItem,
            continueItems = allContinue,
            shelfContinueItems = shelfContinueItems,
            watchLaterItems = watchLaterItems,
            unfinishedSmartShelfId = meta.unfinishedSmartShelfId,
            unreadInboxCount = meta.unreadInboxCount,
            totalHistoryCount = activity.watches.size + activity.readings.size,
            tagSubscriptionCount = meta.tagSubscriptionCount,
            siteLabels = siteLabels,
        )
    }

}
