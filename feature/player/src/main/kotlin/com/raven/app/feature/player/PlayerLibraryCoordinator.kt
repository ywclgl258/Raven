package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Personal-library snapshot for the current media target. */
internal data class PlayerPersonalBindings(
    val playbackPreferences: PlaybackPreferences = PlaybackPreferences(),
    val inWatchLater: Boolean = false,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val subscribedTagSlugs: Set<String> = emptySet(),
    val likedTagWeights: List<LikedTagWeight> = emptyList(),
    val cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
    val timeBookmarks: List<TimeBookmark> = emptyList(),
    val downloads: List<DownloadItem> = emptyList(),
    val dictRevision: Long = 0L,
)

/**
 * Personal-library coordinator extracted from [PlayerViewModel]: it owns the reactive bindings for
 * favorites, likes, shelves, time bookmarks, tag subscriptions, cached tags and
 * offline downloads, plus every mutation action exposed by the player UI.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlayerLibraryCoordinator(
    internal val session: PlayerSessionState,
    internal val offline: PlayerOfflinePort,
    internal val playback: PlayerPlaybackPort,
    internal val favorites: FavoriteRepository,
    internal val shelves: ShelfRepository,
    internal val bookmarks: BookmarkRepository,
    internal val likes: LikeRepository?,
    internal val subscriptions: SubscriptionRepository?,
    internal val mediaTagCache: MediaTagCacheRepository?,
    internal val tagDictionaryRepository: TagDictionaryRepository?,
    val tagDictionary: TagDictionary,
    internal val preferences: PreferencesRepository,
) {
    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    internal val tagActions = PlayerTagActions(
        scope = { session.scope },
        dispatchers = session.dispatchers,
        clock = session.clockMs,
        activeSiteId = { session.activeTarget.value?.siteId },
        subscriptions = subscriptions,
        tagDictionaryRepository = tagDictionaryRepository,
        dictionary = tagDictionary,
        message = { text -> session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(text)) },
    )

    val bindings: Flow<PlayerPersonalBindings> = session.activeTarget.flatMapLatest { target ->
        if (target == null) {
            flowOf(PlayerPersonalBindings())
        } else {
            val subscribedTagsFlow: Flow<Set<String>> = subscriptions?.observeSubscriptions(target.siteId)
                ?.map { list -> list.mapTo(linkedSetOf()) { it.slug.trim().lowercase() } }
                ?: flowOf(emptySet())
            val isLikedFlow = likes?.observeIsLiked(target.siteId, target.mediaId) ?: flowOf(false)
            val likedWeightsFlow = likes?.observeTagWeights() ?: flowOf(emptyList())
            val prefsAndFlags = combine(
                preferences.playback.observeEffectivePlaybackPreferences(target.siteId),
                shelves.observeContainingShelfIds(target.siteId, target.mediaId),
                shelves.observeShelvesWithSummary(),
                favorites.observeIsFavorite(target.siteId, FavoriteKind.VIDEO, target.mediaId),
                subscribedTagsFlow,
            ) { prefs, containingIds, allShelves, fav, subTags ->
                PersonalLeftSlice(prefs, containingIds.toSet(), allShelves, fav, subTags)
            }
            val cachedTagsFlow = mediaTagCache?.observeTagsBySite(target.siteId) ?: flowOf(emptyMap())
            val tagsBookmarksDownloads = combine(
                cachedTagsFlow,
                bookmarks.observeTimeBookmarks(target.siteId, target.mediaId),
                offline.observeDownloadsByMedia(target.siteId, target.mediaId),
                ::Triple,
            )
            val likeAndDict = combine(isLikedFlow, likedWeightsFlow, dictRevisionFlow) { liked, weights, rev ->
                Triple(liked, weights, rev)
            }
            combine(prefsAndFlags, tagsBookmarksDownloads, likeAndDict) { left, (cached, marks, downloads), (liked, weights, dictRevision) ->
                PlayerPersonalBindings(
                    playbackPreferences = left.prefs,
                    inWatchLater = Shelf.WATCH_LATER_ID in left.containingShelfIds,
                    shelves = left.shelves,
                    containingShelfIds = left.containingShelfIds,
                    isFavorite = left.isFavorite,
                    isLiked = liked,
                    subscribedTagSlugs = left.favoriteTagSlugs,
                    likedTagWeights = weights,
                    cachedTagsByKey = cached,
                    timeBookmarks = marks,
                    downloads = downloads,
                    dictRevision = dictRevision,
                )
            }
        }
    }
}

private data class PersonalLeftSlice(
    val prefs: PlaybackPreferences,
    val containingShelfIds: Set<String>,
    val shelves: List<ShelfWithSummary>,
    val isFavorite: Boolean,
    val favoriteTagSlugs: Set<String>,
)
