package com.raven.app.feature.player

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
    val blockedTerms: Set<String> = emptySet(),
    val cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
    val timeBookmarks: List<TimeBookmark> = emptyList(),
    val downloads: List<DownloadItem> = emptyList(),
    val dictRevision: Long = 0L,
)

/**
 * Personal-library coordinator extracted from [PlayerViewModel]: it owns the reactive bindings for
 * favorites, likes, shelves, time bookmarks, tag subscriptions/blocked terms, cached tags and
 * offline downloads, plus every mutation action exposed by the player UI.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlayerLibraryCoordinator(
    private val session: PlayerSessionState,
    private val offline: PlayerOfflinePort,
    private val playback: PlayerPlaybackPort,
    private val favorites: FavoriteRepository,
    private val shelves: ShelfRepository,
    private val bookmarks: BookmarkRepository,
    private val blockedTerms: BlockedTermsRepository,
    private val likes: LikeRepository?,
    private val subscriptions: SubscriptionRepository?,
    private val mediaTagCache: MediaTagCacheRepository?,
    private val tagDictionaryRepository: TagDictionaryRepository?,
    val tagDictionary: TagDictionary,
    private val preferences: PreferencesRepository,
) {
    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    private val tagActions = PlayerTagActions(
        scope = { session.scope },
        dispatchers = session.dispatchers,
        clock = session.clockMs,
        activeSiteId = { session.activeTarget.value?.siteId },
        subscriptions = subscriptions,
        preferences = preferences,
        blockedTerms = blockedTerms,
        tagDictionaryRepository = tagDictionaryRepository,
        dictionary = tagDictionary,
        matchesBlockedTerm = ::matchesBlockedTerm,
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
                preferences.observeEffectivePlaybackPreferences(target.siteId),
                shelves.observeContainingShelfIds(target.siteId, target.mediaId),
                shelves.observeShelvesWithSummary(),
                favorites.observeIsFavorite(target.siteId, FavoriteKind.VIDEO, target.mediaId),
                subscribedTagsFlow,
            ) { prefs, containingIds, allShelves, fav, subTags ->
                PersonalLeftSlice(prefs, containingIds.toSet(), allShelves, fav, subTags)
            }
            val cachedTagsFlow = mediaTagCache?.observeTagsBySite(target.siteId) ?: flowOf(emptyMap())
            val termsBookmarksDownloads = combine(
                blockedTerms.observeEffectiveTermsBySite(target.siteId).map { it.toSet() },
                cachedTagsFlow,
                bookmarks.observeTimeBookmarks(target.siteId, target.mediaId),
                offline.observeDownloadsByMedia(target.siteId, target.mediaId),
            ) { blocked, cachedTags, timeBookmarks, downloads ->
                Quad(blocked, cachedTags, timeBookmarks, downloads)
            }
            val likeAndDict = combine(isLikedFlow, likedWeightsFlow, dictRevisionFlow) { liked, weights, rev ->
                Triple(liked, weights, rev)
            }
            combine(prefsAndFlags, termsBookmarksDownloads, likeAndDict) { left, right, (liked, weights, dictRevision) ->
                PlayerPersonalBindings(
                    playbackPreferences = left.prefs,
                    inWatchLater = Shelf.WATCH_LATER_ID in left.containingShelfIds,
                    shelves = left.shelves,
                    containingShelfIds = left.containingShelfIds,
                    isFavorite = left.isFavorite,
                    isLiked = liked,
                    subscribedTagSlugs = left.favoriteTagSlugs,
                    likedTagWeights = weights,
                    blockedTerms = right.first,
                    cachedTagsByKey = right.second,
                    timeBookmarks = right.third,
                    downloads = right.fourth,
                    dictRevision = dictRevision,
                )
            }
        }
    }

    fun toggleWatchLater() {
        val item = session.currentMediaItem() ?: return
        session.scope.launch {
            val added = shelves.toggleItem(
                shelfId = Shelf.WATCH_LATER_ID,
                item = ShelfItem(
                    shelfId = Shelf.WATCH_LATER_ID,
                    siteId = item.siteId,
                    mediaId = item.id,
                    url = item.url,
                    kind = MediaKind.VIDEO,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    durationSeconds = item.durationSeconds,
                    addedAt = session.clockMs(),
                ),
            )
            session.sideEffects.tryEmit(
                PlayerSideEffect.ShowMessage(if (added) "已加入稍后看" else "已移出稍后看"),
            )
        }
    }

    fun setShelfMembership(shelfId: String, add: Boolean) {
        val item = session.currentMediaItem() ?: return
        session.scope.launch(session.dispatchers.io) {
            if (add) {
                shelves.addItem(
                    shelfId = shelfId,
                    item = ShelfItem(
                        shelfId = shelfId,
                        siteId = item.siteId,
                        mediaId = item.id,
                        url = item.url,
                        kind = MediaKind.VIDEO,
                        title = item.title,
                        coverUrl = item.coverUrl,
                        durationSeconds = item.durationSeconds,
                        addedAt = session.clockMs(),
                    ),
                )
            } else {
                shelves.removeItem(shelfId, item.siteId, item.id)
            }
        }
    }

    fun createShelfAndAdd(name: String) {
        val trimmed = name.trim()
        val item = session.currentMediaItem() ?: return
        if (trimmed.isEmpty()) return
        session.scope.launch(session.dispatchers.io) {
            val created = shelves.createShelf(name = trimmed)
            shelves.addItem(
                shelfId = created.id,
                item = ShelfItem(
                    shelfId = created.id,
                    siteId = item.siteId,
                    mediaId = item.id,
                    url = item.url,
                    kind = MediaKind.VIDEO,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    durationSeconds = item.durationSeconds,
                    addedAt = session.clockMs(),
                ),
            )
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已加入片单「${created.name}」"))
        }
    }

    fun toggleFavorite() {
        val item = session.currentMediaItem() ?: return
        session.scope.launch {
            val added = favorites.toggle(
                FavoriteItem(
                    siteId = item.siteId,
                    targetId = item.id,
                    kind = FavoriteKind.VIDEO,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    addedAt = session.clockMs(),
                ),
            )
            session.sideEffects.tryEmit(
                PlayerSideEffect.ShowMessage(if (added) "已收藏视频" else "已取消收藏"),
            )
        }
    }

    fun enqueueDownload(stream: VideoStream? = null, groupName: String = "") {
        val item = session.currentMediaItem() ?: return
        if (item.siteId.isLocal) {
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("本地视频已在设备中"))
            return
        }
        session.scope.launch {
            runCatching {
                val chosen = stream
                    ?: session.localState.value.detail?.downloadStreams?.firstOrNull()
                    ?: playback.state.value.currentStream
                    ?: session.localState.value.detail?.streams?.firstOrNull()
                if (chosen != null) {
                    offline.enqueueVideo(item, chosen, groupName = groupName.trim())
                } else {
                    offline.enqueueVideoWithPreferredQuality(item, groupName = groupName.trim())
                }
            }.onSuccess {
                session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已加入下载队列"))
            }.onFailure { error ->
                session.sideEffects.tryEmit(
                    PlayerSideEffect.ShowMessage(error.message ?: "无法加入下载队列"),
                )
            }
        }
    }

    fun addTimeBookmark(
        label: String,
        groupName: String,
        positionMs: Long,
        durationMs: Long,
        endPositionMs: Long? = null,
    ) {
        val item = session.currentMediaItem() ?: return
        val cleanLabel = label.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_LABEL_LENGTH)
        val cleanGroup = groupName.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_GROUP_LENGTH)
        session.scope.launch {
            bookmarks.saveTimeBookmark(
                TimeBookmark(
                    id = "",
                    siteId = item.siteId,
                    mediaId = item.id,
                    url = item.url,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs,
                    label = cleanLabel,
                    groupName = cleanGroup,
                    createdAt = session.clockMs(),
                    endPositionMs = endPositionMs,
                ),
            )
            session.sideEffects.tryEmit(
                PlayerSideEffect.ShowMessage(
                    "已添加书签 ${formatBookmarkPosition(positionMs.coerceAtLeast(0L), endPositionMs)}",
                ),
            )
        }
    }

    fun updateTimeBookmark(
        bookmark: TimeBookmark,
        label: String,
        groupName: String,
    ) {
        val cleanLabel = label.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_LABEL_LENGTH)
        val cleanGroup = groupName.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_GROUP_LENGTH)
        session.scope.launch {
            bookmarks.saveTimeBookmark(
                bookmark.copy(
                    label = cleanLabel,
                    groupName = cleanGroup,
                ),
            )
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("书签已更新"))
        }
    }

    fun deleteTimeBookmark(bookmarkId: String) {
        session.scope.launch {
            bookmarks.deleteTimeBookmark(bookmarkId)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("书签已删除"))
        }
    }

    fun toggleLike() {
        val repo = likes ?: return
        val target = session.activeTarget.value ?: return
        val detail = session.localState.value.detail
        val item = detail?.item
        val title = item?.title?.takeIf { it.isNotBlank() } ?: target.title.ifBlank { target.mediaId }
        val url = item?.url?.takeIf { it.isNotBlank() } ?: target.url
        val cover = item?.coverUrl?.takeIf { it.isNotBlank() } ?: target.coverUrl
        val authorName = (detail?.authors?.firstOrNull() ?: item?.author)?.name.orEmpty()
        val allTags = buildList {
            detail?.tags?.let(::addAll)
            detail?.characters?.let(::addAll)
            detail?.categories?.let(::addAll)
            item?.tags?.let(::addAll)
        }.distinctBy { LikeRecommendationEngine.canonicalTagKey(it) }

        session.scope.launch {
            val liked = repo.toggle(
                LikedMedia(
                    siteId = target.siteId,
                    mediaId = target.mediaId,
                    kind = MediaKind.VIDEO,
                    title = title,
                    url = url,
                    coverUrl = cover,
                    authorName = authorName,
                    tags = allTags,
                    likedAt = session.clockMs(),
                ),
            )
            session.sideEffects.tryEmit(
                PlayerSideEffect.ShowMessage(
                    if (liked) {
                        if (allTags.isNotEmpty()) "已点赞 · 已记录 ${allTags.size} 个标签偏好" else "已点赞"
                    } else {
                        "已取消点赞"
                    },
                ),
            )
        }
    }

    fun toggleTagSubscription(tag: TagRef) = tagActions.toggleSubscription(tag)

    fun toggleTagFavorite(tag: TagRef) = tagActions.toggleFavorite(tag)

    fun toggleTagBlocked(tag: TagRef) = tagActions.toggleBlocked(tag)

    fun saveCustomTagTranslation(tag: TagRef, chineseName: String) =
        tagActions.saveCustomTranslation(tag, chineseName)

    fun cacheDetailTags(siteId: SiteId, mediaId: String, detail: VideoDetail) {
        val repo = mediaTagCache ?: return
        if (siteId.isLocal || mediaId.isBlank()) return
        if (session.latestAppSettings.value.isIncognitoForSite(siteId) ||
            preferences.isIncognitoForSite(siteId)
        ) {
            return
        }
        val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
        if (allTags.isEmpty()) return
        session.scope.launch(session.dispatchers.io) {
            val incognito = runCatching { preferences.currentSettings().isIncognitoForSite(siteId) }
                .getOrDefault(false)
            if (!incognito) {
                runCatching { repo.upsertTags(siteId, mediaId, allTags) }
            }
        }
    }

    /** Same matching rules the detail tag chips and the UI's block filter use. */
    fun matchesBlockedTerm(tag: TagRef, blockedTerm: String): Boolean {
        val slugOrLabel = tag.slug.ifBlank { tag.label }
        val tagCandidates = buildSet {
            val norm = ContentFilter.normalizeTerm(slugOrLabel)
            if (norm.isNotEmpty()) add(norm)
            val bare = ContentFilter.canonicalizeForMatching(slugOrLabel)
            if (bare.isNotEmpty()) add(bare)
            addAll(tagDictionary.expandSynonyms(slugOrLabel))
            if (tag.label.isNotBlank() && tag.label != slugOrLabel) {
                addAll(tagDictionary.expandSynonyms(tag.label))
            }
        }
        val bNorm = ContentFilter.normalizeTerm(blockedTerm)
        val bBare = ContentFilter.canonicalizeForMatching(blockedTerm)
        if (bNorm in tagCandidates || bBare in tagCandidates) return true
        return tagDictionary.expandSynonyms(blockedTerm).any { it in tagCandidates }
    }
}

private data class PersonalLeftSlice(
    val prefs: PlaybackPreferences,
    val containingShelfIds: Set<String>,
    val shelves: List<ShelfWithSummary>,
    val isFavorite: Boolean,
    val favoriteTagSlugs: Set<String>,
)

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
