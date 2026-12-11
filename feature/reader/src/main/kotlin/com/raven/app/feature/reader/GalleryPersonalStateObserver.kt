package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.raven.app.core.database.repository.observeSeriesFollows

/** [GalleryPersonalStateObserver] 的仓储依赖。 */
internal data class GalleryPersonalStateObserverDependencies(
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val history: HistoryRepository,
    val bookmarks: BookmarkRepository,
    val shelves: ShelfRepository,
    val downloads: GalleryDownloadGateway,
    val preferences: PreferencesRepository,
    val likes: LikeRepository?,
    val subscriptions: SubscriptionRepository,
    val favorites: FavoriteRepository,
    val mediaTags: MediaTagCacheRepository?,
    val translations: TagDictionaryRepository?,
)

/** [GalleryPersonalStateObserver] 写入的视图状态与协作对象。 */
internal data class GalleryPersonalStateObserverBindings(
    val state: MutableStateFlow<GalleryDetailUiState>,
    val tagDictionary: TagDictionary,
    val similar: GallerySimilarController,
)

/** Keeps gallery and chapter personal state in sync with the repositories for this destination. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class GalleryPersonalStateObserver(
    dependencies: GalleryPersonalStateObserverDependencies,
    bindings: GalleryPersonalStateObserverBindings,
) {
    private val scope = dependencies.scope
    private val dispatchers = dependencies.dispatchers
    private val history = dependencies.history
    private val bookmarks = dependencies.bookmarks
    private val shelves = dependencies.shelves
    private val downloads = dependencies.downloads
    private val preferences = dependencies.preferences
    private val likes = dependencies.likes
    private val subscriptions = dependencies.subscriptions
    private val favorites = dependencies.favorites
    private val mediaTags = dependencies.mediaTags
    private val translations = dependencies.translations
    private val state = bindings.state
    private val tagDictionary = bindings.tagDictionary
    private val similar = bindings.similar

    private val siteId = state.value.siteId
    private val routeMediaId = state.value.mediaId
    private val activeMediaId = MutableStateFlow(routeMediaId)

    fun start(seriesFollowSupported: Boolean) {
        observeSiteHistory()
        observeActiveWork()
        observeSiteDownloads()
        observeTutorial()
        likes?.let(::observeLikes)
        observeShelves()
        state.update { it.copy(seriesFollowSupported = seriesFollowSupported) }
        observeSeriesFollows()
        observeTagsAndFavorites()
    }

    fun setActiveMediaId(mediaId: String) {
        activeMediaId.value = mediaId
    }

    fun cacheDetailTags(detail: GalleryDetail) {
        val repository = mediaTags ?: return
        val targetMediaId = detail.item.id.ifBlank { routeMediaId }
        if (siteId.isLocal || targetMediaId.isBlank()) return
        val allTags = detail.allWorkTags()
        val authorTags = (detail.authors.ifEmpty { listOfNotNull(detail.item.author) })
            .map { TagRef(it.id.ifBlank { it.name }, it.name.ifBlank { it.id }, "author", it.url) }.filter { it.slug.isNotBlank() }
        if (allTags.isEmpty() && authorTags.isEmpty()) return
        scope.launch(dispatchers.io) {
            val incognito = readerResult { preferences.currentSettings().isIncognitoForSite(siteId) }
                .getOrDefault(true) || preferences.privacy.isIncognitoForSite(siteId)
            if (incognito) return@launch
            if (allTags.isNotEmpty()) readerResult { repository.upsertTags(siteId, targetMediaId, allTags) }
            if (authorTags.isNotEmpty()) readerResult { repository.upsertAuthors(siteId, targetMediaId, authorTags) }
        }
    }

    // Site-wide history powers the chapter picker without running a query for every chapter.
    private fun observeSiteHistory() {
        scope.launch(dispatchers.main) {
            history.observeReadingProgressBySite(siteId).collectLatest { readings ->
                val byMediaId = readings.associateBy { it.mediaId }
                state.update { current ->
                    if (current.readingProgressByMediaId == byMediaId) current
                    else current.copy(readingProgressByMediaId = byMediaId)
                }
            }
        }
    }

    private fun observeActiveWork() = scope.launch(dispatchers.main) {
        activeMediaId.flatMapLatest { observeWorkSnapshot(it) }.collectLatest { applyWorkSnapshot(it) }
    }

    // Site-wide completed downloads power per-chapter badges without querying each chapter.
    private fun observeSiteDownloads() = observeCompletedChapterDownloads(scope, dispatchers, downloads, siteId) { completed ->
        state.update { current ->
            if (current.downloadedChapterIds == completed) current
            else current.copy(downloadedChapterIds = completed)
        }
    }

    private fun observeWorkSnapshot(mediaId: String) = combine(
        history.observeReadingProgress(siteId, mediaId),
        bookmarks.observePageBookmarks(siteId, mediaId),
        shelves.observeContainingShelfIds(siteId, mediaId),
        downloads.observeByMedia(siteId, mediaId),
        combine(preferences.settings, preferences.reader.observeEffectiveReaderPreferences(siteId, mediaId)) { settings, reader ->
            settings.translateTags to reader.mode
        },
    ) { progress, bookmarks, shelfIds, activeDownloads, display ->
        PersonalWorkSnapshot(
            progress = progress, bookmarks = bookmarks, containingShelfIds = shelfIds.toSet(),
            activeDownload = activeDownloads.maxByOrNull { it.updatedAt },
            translateTags = display.first, readerMode = display.second,
        )
    }

    private fun applyWorkSnapshot(snapshot: PersonalWorkSnapshot) {
        state.update {
            it.copy(
                readingProgress = snapshot.progress, pageBookmarks = snapshot.bookmarks,
                containingShelfIds = snapshot.containingShelfIds,
                isInWatchLater = Shelf.WATCH_LATER_ID in snapshot.containingShelfIds,
                activeDownload = snapshot.activeDownload, translateTags = snapshot.translateTags,
                readerMode = snapshot.readerMode,
            )
        }
    }

    private fun observeTutorial() {
        scope.launch(dispatchers.main) {
            preferences.settings.collectLatest { settings ->
                state.update { it.copy(showDetailTutorial = !settings.hasSeenTutorial(FeatureTutorialIds.DETAIL_ACTIONS)) }
            }
        }
    }

    private fun observeLikes(repository: LikeRepository) {
        scope.launch(dispatchers.main) {
            activeMediaId.flatMapLatest { repository.observeIsLiked(siteId, it) }
                .collectLatest { liked -> state.update { it.copy(isLiked = liked) } }
        }
        scope.launch(dispatchers.main) {
            repository.observeTagWeights().collectLatest { weights ->
                similar.updateLikedTagWeights(weights)
                val detail = state.value.detail ?: return@collectLatest
                val candidates = similar.candidates(detail)
                if (candidates.isNotEmpty()) {
                    state.update { it.copy(relatedItems = similar.rank(detail, candidates)) }
                }
            }
        }
    }

    private fun observeShelves() {
        scope.launch(dispatchers.main) {
            shelves.observeShelvesWithSummary().collectLatest { shelves ->
                state.update { it.copy(shelves = shelves) }
            }
        }
    }

    private fun observeSeriesFollows() {
        scope.launch(dispatchers.main) {
            combine(subscriptions.observeSeriesFollows(), state.map { it.detail }) { follows, detail -> follows to detail }
                .collectLatest { (follows, detail) ->
                    val seriesId = detail?.item?.extra?.get("comicId")?.takeIf(String::isNotBlank)
                        ?: detail?.item?.id?.substringBefore(':')?.takeIf(String::isNotBlank)
                        ?: return@collectLatest
                    val isFollowed = follows.any { it.siteId == siteId && it.seriesId == seriesId }
                    state.update { it.copy(isSeriesFollowed = isFollowed) }
                }
        }
    }

    private fun observeTagsAndFavorites() {
        val cachedTags = mediaTags?.observeTagsBySite(siteId) ?: flowOf(emptyMap())
        val dictionaryRevision = translations?.observeRevision() ?: flowOf(0L)
        val sitePersonal = combine(
            favorites.observeBySite(siteId), subscriptions.observeSubscriptions(siteId), cachedTags, dictionaryRevision,
        ) { favorites, subscriptions, tags, revision ->
            SitePersonalSnapshot(favorites, subscriptions.mapTo(linkedSetOf()) { it.slug.lowercase() }, tags, revision)
        }
        scope.launch(dispatchers.main) {
            combine(sitePersonal, activeMediaId) { snapshot, mediaId -> snapshot to mediaId }
                .collectLatest { (snapshot, mediaId) -> applySitePersonalSnapshot(snapshot, mediaId) }
        }
    }

    private fun applySitePersonalSnapshot(snapshot: SitePersonalSnapshot, mediaId: String) {
        similar.updateCachedTags(snapshot.cachedTagsByKey)
        val favoritedTags = snapshot.favorites.filter { it.kind == FavoriteKind.TAG }
            .mapTo(linkedSetOf()) { it.targetId.lowercase() }
        state.update { current ->
            val kind = current.detail?.item?.kind
            val isFavorite = snapshot.favorites.any { favorite ->
                favorite.targetId == mediaId && when (kind) {
                    MediaKind.PHOTO -> favorite.kind == FavoriteKind.PHOTO
                    null -> favorite.kind == FavoriteKind.COMIC || favorite.kind == FavoriteKind.PHOTO
                    else -> favorite.kind == FavoriteKind.COMIC
                }
            }
            val tagAction = current.tagAction?.let { action ->
                val slug = tagSubscriptionSlug(action.tag).lowercase()
                action.copy(
                    translatedLabel = tagDisplayLabel(action.tag, current.translateTags, tagDictionary),
                    isFavorited = slug in favoritedTags,
                    isSubscribed = slug in snapshot.subscribedSlugs,
                )
            }
            current.copy(
                isFavorite = isFavorite,
                favoritedTagSlugs = favoritedTags,
                subscribedTagSlugs = snapshot.subscribedSlugs,
                tagDictionaryRevision = snapshot.dictionaryRevision,
                relatedItems = current.detail?.let { similar.rank(it, similar.candidates(it)) }.orEmpty(),
                tagAction = tagAction,
            )
        }
    }

    private data class PersonalWorkSnapshot(
        val progress: ReadingProgress?,
        val bookmarks: List<PageBookmark>,
        val containingShelfIds: Set<String>,
        val activeDownload: DownloadItem?,
        val translateTags: Boolean,
        val readerMode: ReaderMode,
    )
}
