package com.raven.app.feature.reader

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State for the selective page download [com.raven.app.core.designsystem.component.RavenBottomSheet].
 */
class GalleryDetailViewModel(
    private val route: RavenRoute.GalleryDetail,
    private val siteRegistry: SiteRegistry,
    private val pageLoader: ReaderPageLoader,
    private val localLibraryImporter: LocalLibraryImporter,
    private val downloadGateway: GalleryDownloadGateway,
    private val exportGateway: GalleryExportGateway,
    private val historyRepository: HistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val shelfRepository: ShelfRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val preferencesRepository: PreferencesRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    private val likeRepository: LikeRepository? = null,
    private val persistenceScope: CoroutineScope? = null,
) : ViewModel() {

    constructor(
        route: RavenRoute.GalleryDetail,
        siteRegistry: SiteRegistry,
        galleryPageRepository: GalleryPageRepository,
        localLibraryImporter: LocalLibraryImporter,
        downloadCoordinator: DownloadCoordinator,
        galleryExporter: GalleryExporter,
        historyRepository: HistoryRepository,
        favoriteRepository: FavoriteRepository,
        shelfRepository: ShelfRepository,
        bookmarkRepository: BookmarkRepository,
        blockedTermsRepository: BlockedTermsRepository,
        subscriptionRepository: SubscriptionRepository,
        preferencesRepository: PreferencesRepository,
        dispatchers: AppDispatchers,
        tagDictionary: TagDictionary = TagDictionary.default,
        clock: () -> Long = System::currentTimeMillis,
        mediaTagCacheRepository: MediaTagCacheRepository? = null,
        tagDictionaryRepository: TagDictionaryRepository? = null,
        likeRepository: LikeRepository? = null,
        persistenceScope: CoroutineScope? = null,
    ) : this(
        route = route,
        siteRegistry = siteRegistry,
        pageLoader = RepositoryReaderPageLoader(galleryPageRepository),
        localLibraryImporter = localLibraryImporter,
        downloadGateway = CoordinatorGalleryDownloadGateway(downloadCoordinator),
        exportGateway = MediaGalleryExportGateway(galleryExporter),
        historyRepository = historyRepository,
        favoriteRepository = favoriteRepository,
        shelfRepository = shelfRepository,
        bookmarkRepository = bookmarkRepository,
        blockedTermsRepository = blockedTermsRepository,
        subscriptionRepository = subscriptionRepository,
        preferencesRepository = preferencesRepository,
        dispatchers = dispatchers,
        tagDictionary = tagDictionary,
        clock = clock,
        mediaTagCacheRepository = mediaTagCacheRepository,
        tagDictionaryRepository = tagDictionaryRepository,
        likeRepository = likeRepository,
        persistenceScope = persistenceScope,
    )

    private val parsedSiteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    private val siteId: SiteId = parsedSiteId ?: SiteId.GLOBAL
    private val isInvalidSiteId: Boolean = parsedSiteId == null
    private val mediaId: String = route.mediaId
    private val url: String = route.url
    private val offlineOnly: Boolean = route.offlineOnly

    private val plugin = if (isInvalidSiteId) null else siteRegistry.get(siteId)
    private val descriptor: SiteDescriptor? = plugin?.descriptor

    private val _uiState = MutableStateFlow(
        GalleryDetailUiState(
            siteId = siteId,
            mediaId = mediaId,
            url = url,
            siteDescriptor = descriptor,
            siteDisplayName = when {
                isInvalidSiteId -> route.siteId
                siteId.isLocal -> "本地导入"
                descriptor != null -> descriptor.displayName
                else -> siteId.value
            },
            isLocal = !isInvalidSiteId && siteId.isLocal,
        ),
    )
    val uiState: StateFlow<GalleryDetailUiState> = _uiState.asStateFlow()

    private val commands = ReaderPendingCommands<GalleryDetailEvent.RequestSaveDocument>()
    internal val pendingCommands = commands.state
    internal suspend fun handleCommand(id: Long, action: suspend (GalleryDetailEvent.RequestSaveDocument) -> Unit) =
        commands.handle(id, action)

    override fun onCleared() {
        val abandoned = commands.close().map { it.prepared }
        val gateway = exportGateway
        if (abandoned.isNotEmpty()) persistenceScope?.launch(dispatchers.io) {
            abandoned.forEach { gateway.discard(it) }
        }
        super.onCleared()
    }

    /** Selective download sheet + page-range validation (see [GalleryDownloadPlanner]). */
    private val downloadPlanner = GalleryDownloadPlanner(
        scope = viewModelScope,
        dispatchers = dispatchers,
        gateway = downloadGateway,
        isLocal = { siteId.isLocal },
        uiState = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        snackbar = ::emitSnackbar,
    )


    /** Tag/author long-press sheet state + subscriptions/blocks (see [GalleryTagActionController]). */
    private val tagActions = GalleryTagActionController(
        siteId = siteId,
        scope = viewModelScope,
        dispatchers = dispatchers,
        clock = clock,
        favorites = favoriteRepository,
        subscriptions = subscriptionRepository,
        preferences = preferencesRepository,
        blockedTerms = blockedTermsRepository,
        tagDictionaryRepository = tagDictionaryRepository,
        dictionary = tagDictionary,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        snackbar = ::emitSnackbar,
        label = ::formatTagLabel,
        translateLabel = ::formatTagLabelInternal,
    )


    private var loadJob: Job? = null
    private val activeMediaId = MutableStateFlow(mediaId)

    /** Similar-work discovery + reactive ranking state (see [GallerySimilarController]). */
    private val similar = GallerySimilarController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteId = siteId,
        plugin = { plugin },
        dictionary = tagDictionary,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
    )

    /** Serial chapter loading, auto-resume, and series follow (see [GalleryChapterController]). */
    private val chapters = GalleryChapterController(
        siteId = siteId,
        mediaId = mediaId,
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteRegistry = siteRegistry,
        pageLoader = pageLoader,
        history = historyRepository,
        favorites = favoriteRepository,
        subscriptions = subscriptionRepository,
        dictionary = tagDictionary,
        plugin = { plugin },
        cachedTagsByKey = { similar.cachedTags() },
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        snackbar = ::emitSnackbar,
        setActiveMediaId = { id -> activeMediaId.value = id },
        onChapterResumed = { resumedDetail, resumedId ->
            cacheDetailTags(resumedDetail)
            similar.resetFor(resumedDetail)
            similar.refresh(resumedDetail, resumedId)
        },
    )

    /** CBZ export + SAF commit flow (see [GalleryExportController]). */
    private val exporter = GalleryExportController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteId = siteId,
        mediaId = mediaId,
        descriptor = { descriptor },
        preferences = preferencesRepository,
        gateway = exportGateway,
        pageLoader = pageLoader,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        snackbar = ::emitSnackbar,
        emitEvent = commands::publish,
    )

    init {
        observeLocalPersonalState()
        loadDetail()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLocalPersonalState() {
        if (isInvalidSiteId) return
        // Site-wide history powers per-chapter read markers and "下一未读" without per-chapter queries.
        viewModelScope.launch(dispatchers.main) {
            historyRepository.observeReadingProgressBySite(siteId).collectLatest { history ->
                val byMediaId = history.associateBy { it.mediaId }
                _uiState.update { state ->
                    if (state.readingProgressByMediaId == byMediaId) {
                        state
                    } else {
                        state.copy(readingProgressByMediaId = byMediaId)
                    }
                }
            }
        }
        // Combine reading progress, bookmarks, watch-later / shelf membership, and downloads
        // keyed by the active work/chapter id so serial auto-resume stays synchronized.
        viewModelScope.launch(dispatchers.main) {
            activeMediaId.flatMapLatest { targetMediaId ->
                combine(
                    historyRepository.observeReadingProgress(siteId, targetMediaId),
                    bookmarkRepository.observePageBookmarks(siteId, targetMediaId),
                    shelfRepository.observeContainingShelfIds(siteId, targetMediaId),
                    downloadGateway.observeByMedia(siteId, targetMediaId),
                    preferencesRepository.settings,
                ) { progress, bookmarks, shelfIds, downloads, settings ->
                    PersonalBaseSnapshot(
                        progress = progress,
                        bookmarks = bookmarks,
                        containingShelfIds = shelfIds.toSet(),
                        activeDownload = downloads.maxByOrNull { it.updatedAt },
                        translateTags = settings.translateTags,
                        blockTagsGlobally = settings.blockTagsGlobally,
                    )
                }
            }.collectLatest { snapshot ->
                _uiState.update { state ->
                    state.copy(
                        readingProgress = snapshot.progress,
                        pageBookmarks = snapshot.bookmarks,
                        containingShelfIds = snapshot.containingShelfIds,
                        isInWatchLater = Shelf.WATCH_LATER_ID in snapshot.containingShelfIds,
                        activeDownload = snapshot.activeDownload,
                        translateTags = snapshot.translateTags,
                        blockTagsGlobally = snapshot.blockTagsGlobally,
                    )
                }
            }
        }

        // Observe tutorial flag and local like state + liked tag weights.
        viewModelScope.launch(dispatchers.main) {
            preferencesRepository.settings.collectLatest { settings ->
                _uiState.update {
                    it.copy(showDetailTutorial = !settings.hasSeenTutorial(FeatureTutorialIds.DETAIL_ACTIONS))
                }
            }
        }
        likeRepository?.let { likesRepo ->
            viewModelScope.launch(dispatchers.main) {
                activeMediaId.flatMapLatest { targetMediaId ->
                    likesRepo.observeIsLiked(siteId, targetMediaId)
                }.collectLatest { liked ->
                    _uiState.update { it.copy(isLiked = liked) }
                }
            }
            viewModelScope.launch(dispatchers.main) {
                likesRepo.observeTagWeights().collectLatest { weights ->
                    similar.updateLikedTagWeights(weights)
                    val detail = _uiState.value.detail ?: return@collectLatest
                    val candidates = similar.candidates(detail)
                    if (candidates.isNotEmpty()) {
                        _uiState.update { state ->
                            state.copy(filteredRelated = similar.rank(detail, candidates, state.blockedTerms))
                        }
                    }
                }
            }
        }

        viewModelScope.launch(dispatchers.main) {
            shelfRepository.observeShelvesWithSummary().collectLatest { shelves ->
                _uiState.update { it.copy(shelves = shelves) }
            }
        }

        _uiState.update { it.copy(seriesFollowSupported = plugin?.seriesSource != null) }

        viewModelScope.launch(dispatchers.main) {
            combine(
                subscriptionRepository.observeSeriesFollows(),
                _uiState.map { it.detail },
            ) { follows, detail -> follows to detail }
                .collectLatest { (follows, detail) ->
                    val sid = detail?.item?.extra?.get("comicId")?.takeIf { it.isNotBlank() }
                        ?: detail?.item?.id?.substringBefore(':')?.takeIf { it.isNotBlank() }
                        ?: return@collectLatest
                    _uiState.update { state ->
                        state.copy(isSeriesFollowed = follows.any { it.siteId == siteId && it.seriesId == sid })
                    }
                }
        }

        // Combine site favorites, tag subscriptions, effective blocked terms, cached tags, and dictionary revision.
        val cachedTagsFlow = mediaTagCacheRepository?.observeTagsBySite(siteId) ?: flowOf(emptyMap())
        val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)
        viewModelScope.launch(dispatchers.main) {
            combine(
                combine(
                    favoriteRepository.observeBySite(siteId),
                    subscriptionRepository.observeSubscriptions(siteId),
                    blockedTermsRepository.observeEffectiveTermsBySite(siteId),
                    cachedTagsFlow,
                    dictRevisionFlow,
                ) { favorites, subscriptions, blocked, cachedTags, dictRevision ->
                    SitePersonalSnapshot(
                        favorites = favorites,
                        subscribedSlugs = subscriptions.mapTo(linkedSetOf()) { it.slug.lowercase() },
                        blockedTerms = blocked.mapTo(linkedSetOf()) { ContentFilter.normalizeTerm(it) },
                        cachedTagsByKey = cachedTags,
                        dictRevision = dictRevision,
                    )
                },
                activeMediaId,
            ) { snapshot, currentTargetId ->
                snapshot to currentTargetId
            }.collectLatest { (snapshot, currentTargetId) ->
                similar.updateCachedTags(snapshot.cachedTagsByKey)
                _uiState.update { state ->
                    val detailKind = state.detail?.item?.kind
                    val isWorkFav = snapshot.favorites.any { fav ->
                        fav.targetId == currentTargetId && (
                            (detailKind == MediaKind.PHOTO && fav.kind == FavoriteKind.PHOTO) ||
                                (detailKind != MediaKind.PHOTO && fav.kind == FavoriteKind.COMIC) ||
                                (detailKind == null && (fav.kind == FavoriteKind.COMIC || fav.kind == FavoriteKind.PHOTO))
                            )
                    }
                    val favTagSlugs = snapshot.favorites
                        .filter { it.kind == FavoriteKind.TAG }
                        .mapTo(linkedSetOf()) { it.targetId.lowercase() }
                    val updatedTagAction = state.tagAction?.let { action ->
                        val normSlug = subscriptionSlug(action.tag).lowercase()
                        action.copy(
                            translatedLabel = formatTagLabelInternal(action.tag, state.translateTags),
                            isFavorited = normSlug in favTagSlugs,
                            isSubscribed = normSlug in snapshot.subscribedSlugs,
                            isBlocked = matchesBlockedTerms(action.tag, snapshot.blockedTerms),
                        )
                    }
                    val filteredRelated = state.detail?.let { detail ->
                        similar.rank(detail, similar.candidates(detail), snapshot.blockedTerms, snapshot.cachedTagsByKey)
                    } ?: emptyList()
                    state.copy(
                        isFavorite = isWorkFav,
                        favoritedTagSlugs = favTagSlugs,
                        subscribedTagSlugs = snapshot.subscribedSlugs,
                        blockedTerms = snapshot.blockedTerms,
                        tagDictionaryRevision = snapshot.dictRevision,
                        filteredRelated = filteredRelated,
                        tagAction = updatedTagAction,
                    )
                }
            }
        }
    }

    fun loadDetail(forceRefresh: Boolean = false) {
        if (!forceRefresh && loadJob?.isActive == true) return
        loadJob?.cancel()
        similar.cancel()
        chapters.cancelLoading()
        loadJob = viewModelScope.launch(dispatchers.io) {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    authRequired = false,
                    authMessage = null,
                    challengeRequired = false,
                )
            }

            if (isInvalidSiteId) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "无效的站点标识：${route.siteId}",
                    )
                }
                return@launch
            }

            // Pre-check auth gate on auth-gated sites (e.g., ExHentai) before firing network load.
            val currentPlugin = plugin
            if (!offlineOnly && !siteId.isLocal && currentPlugin != null && currentPlugin.authProvider.requiresAuthGate) {
                val authState = readerResult { currentPlugin.authProvider.currentAuthState() }.getOrNull()
                if (authState?.isAuthenticated != true) {
                    val accessNote = descriptor?.accessNote
                    withContext(dispatchers.main) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                authRequired = true,
                                authMessage = accessNote?.takeIf(String::isNotBlank)
                                    ?: "访问 ${it.siteDisplayName} 图集需要先完成账号登录或导入 Cookie。",
                            )
                        }
                    }
                    return@launch
                }
            }

            try {
                val localBookSize = if (siteId.isLocal) {
                    val bookId = LocalLibraryImporter.parseLocalBookId(url) ?: mediaId
                    localLibraryImporter.getBook(bookId)?.let { book ->
                        LocalLibraryImporter.formatHumanBytes(book.bytes)
                    }
                } else {
                    null
                }

                val snapshot = pageLoader.loadDetail(
                    siteId = siteId,
                    mediaId = mediaId,
                    url = url,
                    offlineOnly = offlineOnly,
                )
                val resolvedId = snapshot.detail.item.id.ifBlank { mediaId }
                val favoriteKind = favoriteKindFor(snapshot.detail.item.kind)
                val isFavNow = readerResult {
                    favoriteRepository.isFavorite(siteId, favoriteKind, resolvedId)
                }.getOrDefault(_uiState.value.isFavorite)
                withContext(dispatchers.main) {
                    activeMediaId.value = resolvedId
                    cacheDetailTags(snapshot.detail)

                    similar.resetFor(snapshot.detail)

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = snapshot.detail,
                            workSeriesId = chapters.resolveWorkSeriesId(snapshot.detail),
                            filteredRelated = similar.rank(snapshot.detail, snapshot.detail.related, it.blockedTerms),
                            downloadedPages = snapshot.downloadedPages,
                            isOfflineComplete = snapshot.isComplete,
                            sourceRoot = snapshot.sourceRoot,
                            localSizeLabel = localBookSize ?: snapshot.detail.fileSizeLabel,
                            isFavorite = isFavNow,
                            authRequired = false,
                            authMessage = null,
                            challengeRequired = false,
                            errorMessage = null,
                        )
                    }
                    if (!offlineOnly) {
                        similar.refresh(snapshot.detail, resolvedId)
                        chapters.autoResume(snapshot.detail)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: SiteException.AuthRequired) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authRequired = true,
                        authMessage = auth.message.takeIf(String::isNotBlank)
                            ?: descriptor?.accessNote
                            ?: "该站点需要有效登录会话后才能查看图集详情。",
                        challengeRequired = false,
                        errorMessage = null,
                    )
                }
            } catch (error: Throwable) {
                val isChallenge = error is SiteException.Forbidden && error.isChallenge
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        challengeRequired = isChallenge,
                        errorMessage = error.message?.takeIf(String::isNotBlank) ?: "图集详情加载失败",
                    )
                }
            }
        }
    }

    /** 手动刷新章节列表（详情页「选集」面板打开时调用）。 */
    fun refreshChapters() = chapters.refreshChapters()

    fun toggleSeriesFollow() = chapters.toggleSeriesFollow()

    fun formatTagLabel(tag: TagRef): String =
        formatTagLabelInternal(tag, _uiState.value.translateTags)

    fun isTagBlocked(tag: TagRef): Boolean =
        matchesBlockedTerms(tag, _uiState.value.blockedTerms)

    private fun formatTagLabelInternal(tag: TagRef, translateTags: Boolean): String =
        tagDisplayLabel(tag, translateTags, tagDictionary)

    fun toggleFavorite() {
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        val kind = favoriteKindFor(item.kind)
        viewModelScope.launch(dispatchers.io) {
            val added = favoriteRepository.toggle(
                FavoriteItem(
                    siteId = item.siteId,
                    targetId = item.id,
                    kind = kind,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    addedAt = clock(),
                ),
            )
            emitSnackbar(if (added) "已加入收藏" else "已取消收藏")
        }
    }

    fun toggleWatchLater() {
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        // 漫画/写真靠阅读进度续读，稍后看只对视频有意义；旧入口也不能再写入。
        if (!item.kind.isVideo) return
        viewModelScope.launch(dispatchers.io) {
            val added = shelfRepository.toggleItem(
                shelfId = Shelf.WATCH_LATER_ID,
                item = ShelfItem(
                    shelfId = Shelf.WATCH_LATER_ID,
                    siteId = item.siteId,
                    mediaId = item.id,
                    url = item.url,
                    kind = item.kind,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    addedAt = clock(),
                    pageCount = detail.pageCount,
                ),
            )
            emitSnackbar(if (added) "已加入稍后看" else "已移出稍后看")
        }
    }

    fun toggleLike() {
        val repo = likeRepository ?: return
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        val allTags = (detail.tags + detail.characters + detail.categories + item.tags)
            .distinctBy { LikeRecommendationEngine.canonicalTagKey(it) }
        val authorName = (detail.authors.firstOrNull() ?: item.author)?.name.orEmpty()
        viewModelScope.launch(dispatchers.io) {
            val liked = repo.toggle(
                LikedMedia(
                    siteId = item.siteId,
                    mediaId = item.id,
                    kind = item.kind,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    authorName = authorName,
                    tags = allTags,
                    likedAt = clock(),
                ),
            )
            emitSnackbar(
                if (liked) {
                    if (allTags.isNotEmpty()) "已点赞 · 已记录 ${allTags.size} 个标签偏好" else "已点赞"
                } else {
                    "已取消点赞"
                },
            )
        }
    }

    fun completeDetailTutorial() {
        _uiState.update { it.copy(showDetailTutorial = false) }
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialSeen(FeatureTutorialIds.DETAIL_ACTIONS)
        }
    }

    fun skipAllTutorials() {
        _uiState.update { it.copy(showDetailTutorial = false) }
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
    }

    fun openShelfPicker() {
        if (_uiState.value.detail == null) return
        _uiState.update { it.copy(showShelfPicker = true) }
    }

    fun dismissShelfPicker() {
        _uiState.update { it.copy(showShelfPicker = false) }
    }

    fun setShelfMembership(shelfId: String, add: Boolean) {
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                if (add) {
                    shelfRepository.addItem(
                        shelfId = shelfId,
                        item = ShelfItem(
                            shelfId = shelfId,
                            siteId = item.siteId,
                            mediaId = item.id,
                            url = item.url,
                            kind = item.kind,
                            title = item.title,
                            coverUrl = item.coverUrl,
                            addedAt = clock(),
                            pageCount = detail.pageCount,
                        ),
                    )
                } else {
                    shelfRepository.removeItem(shelfId, item.siteId, item.id)
                }
            }.onFailure { err ->
                emitSnackbar(err.message?.takeIf(String::isNotBlank) ?: "更新片单失败")
            }
        }
    }

    fun createShelfAndAdd(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val created = shelfRepository.createShelf(name = clean)
                shelfRepository.addItem(
                    shelfId = created.id,
                    item = ShelfItem(
                        shelfId = created.id,
                        siteId = item.siteId,
                        mediaId = item.id,
                        url = item.url,
                        kind = item.kind,
                        title = item.title,
                        coverUrl = item.coverUrl,
                        addedAt = clock(),
                        pageCount = detail.pageCount,
                    ),
                )
                created
            }.onSuccess { created ->
                emitSnackbar("已加入片单「${created.name}」")
            }.onFailure { err ->
                emitSnackbar(err.message?.takeIf(String::isNotBlank) ?: "创建片单失败")
            }
        }
    }

    fun deleteBookmark(bookmarkId: String) {
        viewModelScope.launch(dispatchers.io) {
            bookmarkRepository.deletePageBookmark(bookmarkId)
            emitSnackbar("已删除页码书签")
        }
    }

    // ---- Selective Page Download Sheet ----

    fun openDownloadSheet() = downloadPlanner.openDownloadSheet()

    fun dismissDownloadSheet() = downloadPlanner.dismissDownloadSheet()

    fun setDownloadAll(downloadAll: Boolean) = downloadPlanner.setDownloadAll(downloadAll)

    fun updateDownloadRangeInput(raw: String) = downloadPlanner.updateDownloadRangeInput(raw)

    fun confirmDownload() = downloadPlanner.confirmDownload()

    /** Canonical subscription key; some plugins expose only a readable label without a slug. */
    private fun subscriptionSlug(tag: TagRef): String =
        tag.slug.trim().ifBlank { tag.label.trim() }

    // ---- Tag / Author Long-Press Action Sheet（实现见 GalleryTagActionController）----

    fun openTagActions(tag: TagRef) = tagActions.open(tag)

    fun dismissTagActions() = tagActions.dismissTag()

    fun openAuthorActions(author: AuthorRef) = tagActions.openAuthor(author)

    fun dismissAuthorActions() = tagActions.dismissAuthor()

    fun toggleTagFavorite(tag: TagRef) = tagActions.toggleFavorite(tag)

    fun toggleTagSubscription(tag: TagRef) = tagActions.toggleSubscription(tag)

    fun toggleTagBlocked(tag: TagRef) = tagActions.toggleBlocked(tag)

    fun saveCustomTagTranslation(tag: TagRef, chineseName: String) =
        tagActions.saveCustomTranslation(tag, chineseName)

    // ---- CBZ Export（实现见 GalleryExportController）----

    fun exportCbz(selectedPages: List<Int>? = null) = exporter.exportCbz(selectedPages)

    fun completeSafExport(
        prepared: PreparedExport,
        targetUri: Uri?,
        contentResolver: ContentResolver,
    ) = exporter.completeSafExport(prepared, targetUri, contentResolver)

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun emitSnackbar(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    private fun cacheDetailTags(detail: GalleryDetail) {
        val repo = mediaTagCacheRepository ?: return
        val targetMediaId = detail.item.id.ifBlank { mediaId }
        if (siteId.isLocal || targetMediaId.isBlank()) return
        val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
        if (allTags.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val incognito = readerResult { preferencesRepository.currentSettings().isIncognitoForSite(siteId) }
                .getOrDefault(true) || preferencesRepository.isIncognitoForSite(siteId)
            if (incognito) return@launch
            readerResult { repo.upsertTags(siteId, targetMediaId, allTags) }
        }
    }

    private fun matchesBlockedTerms(tag: TagRef, blockedTerms: Set<String>): Boolean =
        tagMatchesBlockedTerms(tag, blockedTerms, tagDictionary)

    private fun favoriteKindFor(kind: MediaKind): FavoriteKind = favoriteKindOf(kind)

    private data class PersonalBaseSnapshot(
        val progress: ReadingProgress?,
        val bookmarks: List<PageBookmark>,
        val containingShelfIds: Set<String>,
        val activeDownload: DownloadItem?,
        val translateTags: Boolean,
        val blockTagsGlobally: Boolean,
    )

    private data class SitePersonalSnapshot(
        val favorites: List<FavoriteItem>,
        val subscribedSlugs: Set<String>,
        val blockedTerms: Set<String>,
        val cachedTagsByKey: Map<String, List<TagRef>>,
        val dictRevision: Long,
    )
}
