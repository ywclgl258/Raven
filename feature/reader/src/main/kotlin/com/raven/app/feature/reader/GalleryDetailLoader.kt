package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.formatByteSize
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun initialGalleryDetailState(
    route: RavenRoute.GalleryDetail,
    siteId: SiteId?,
    descriptor: SiteDescriptor?,
): GalleryDetailUiState {
    val isLocal = siteId?.isLocal == true
    val displayName = when {
        siteId == null -> route.siteId
        isLocal -> "本地导入"
        else -> descriptor?.displayName ?: siteId.value
    }
    return GalleryDetailUiState(
        siteId = siteId ?: SiteId.GLOBAL,
        mediaId = route.mediaId,
        url = route.url,
        siteDescriptor = descriptor,
        siteDisplayName = displayName,
        isLocal = isLocal,
        offlineOnly = route.offlineOnly,
        placeholderTitle = route.title,
        placeholderCoverUrl = route.coverUrl,
    )
}

/** [GalleryDetailLoader] 的仓储与运行时依赖。 */
internal data class GalleryDetailLoaderDependencies(
    val parsedSiteId: SiteId?,
    val plugin: SitePlugin?,
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val pageLoader: ReaderPageLoader,
    val localLibraryImporter: LocalLibraryImporter,
    val favorites: FavoriteRepository,
    val siteRegistry: SiteRegistry,
    val history: HistoryRepository,
    val subscriptions: SubscriptionRepository,
    val preferences: PreferencesRepository,
    val downloads: GalleryDownloadGateway,
)

/** [GalleryDetailLoader] 共享的视图状态与协作对象。 */
internal data class GalleryDetailLoaderBindings(
    val similar: GallerySimilarController,
    val personal: GalleryPersonalStateObserver,
    val state: MutableStateFlow<GalleryDetailUiState>,
    val snackbar: (String) -> Unit,
)

/** Loads the route's gallery and starts the dependent chapter and recommendation lookups. */
internal class GalleryDetailLoader(
    private val route: RavenRoute.GalleryDetail,
    dependencies: GalleryDetailLoaderDependencies,
    bindings: GalleryDetailLoaderBindings,
) {
    private val parsedSiteId = dependencies.parsedSiteId
    private val plugin = dependencies.plugin
    private val scope = dependencies.scope
    private val dispatchers = dependencies.dispatchers
    private val pageLoader = dependencies.pageLoader
    private val localLibraryImporter = dependencies.localLibraryImporter
    private val favorites = dependencies.favorites
    private val siteRegistry = dependencies.siteRegistry
    private val history = dependencies.history
    private val subscriptions = dependencies.subscriptions
    private val preferences = dependencies.preferences
    private val downloads = dependencies.downloads
    private val similar = bindings.similar
    private val personal = bindings.personal
    private val state = bindings.state
    private val snackbar = bindings.snackbar

    private val descriptor = state.value.siteDescriptor
    private var loadJob: Job? = null
    private val chapters = GalleryChapterController(
        dependencies = GalleryChapterControllerDependencies(
            siteId = state.value.siteId,
            mediaId = route.mediaId,
            scope = scope,
            dispatchers = dispatchers,
            siteRegistry = siteRegistry,
            pageLoader = pageLoader,
            history = history,
            favorites = favorites,
            subscriptions = subscriptions,
            preferences = preferences,
            downloadsGateway = downloads,
        ),
        bindings = GalleryChapterControllerBindings(
            plugin = { plugin },
            state = { state.value },
            update = { state.update(it) },
            snackbar = snackbar,
            setActiveMediaId = personal::setActiveMediaId,
            onChapterResumed = { detail, resolvedId ->
                personal.cacheDetailTags(detail)
                similar.resetFor(detail)
                similar.refresh(detail, resolvedId)
            },
        ),
    )

    fun downloadChapter(chapter: MediaItem) = chapters.batchDownloads.downloadChapter(chapter)

    fun downloadNextUnreadChapters() = chapters.batchDownloads.downloadNextChapters()

    fun load(forceRefresh: Boolean) {
        if (!forceRefresh && loadJob?.isActive == true) return
        loadJob?.cancel()
        similar.cancel()
        chapters.cancelLoading()
        loadJob = scope.launch(dispatchers.main) {
            state.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    authRequired = false,
                    authMessage = null,
                    challengeRequired = false,
                )
            }
            val siteId = parsedSiteId
            if (siteId == null) {
                state.update { it.copy(isLoading = false, errorMessage = "无效的站点标识：${route.siteId}") }
                return@launch
            }
            if (!showAuthGateIfRequired(siteId)) loadFromSource(siteId, forceRefresh)
        }
    }

    fun refreshChapters() {
        if (!route.offlineOnly) chapters.refreshChapters()
    }

    fun toggleSeriesFollow() {
        if (!route.offlineOnly) chapters.toggleSeriesFollow()
    }

    private suspend fun showAuthGateIfRequired(siteId: SiteId): Boolean {
        if (route.offlineOnly || siteId.isLocal) return false
        val authProvider = plugin?.authProvider ?: return false
        if (!authProvider.requiresAuthGate) return false
        val authState = withContext(dispatchers.io) {
            readerResult { authProvider.currentAuthState() }.getOrNull()
        }
        currentCoroutineContext().ensureActive()
        if (authState?.isAuthenticated == true) return false
        val message = descriptor?.accessNote?.takeIf(String::isNotBlank)
            ?: "访问 ${state.value.siteDisplayName} 图集需要先完成账号登录或导入 Cookie。"
        showAuthRequired(message)
        return true
    }

    private suspend fun loadFromSource(siteId: SiteId, forceRefresh: Boolean) {
        val cached = if (!forceRefresh && !route.offlineOnly && !siteId.isLocal) {
            readerResult { withContext(dispatchers.io) { fetchCachedDetail(siteId) } }
                .onFailure { RavenLog.w("GalleryDetail", "Skipping unreadable snapshot (${it.javaClass.simpleName})") }
                .getOrNull()
        } else null
        currentCoroutineContext().ensureActive()
        if (cached != null) {
            applyDetail(cached.first)
            if (cached.second) return
            try {
                val fresh = withContext(dispatchers.io) { fetchDetail(siteId, forceRefresh = true) }
                currentCoroutineContext().ensureActive()
                if (state.value.detail == cached.first.snapshot.detail && fresh.snapshot != cached.first.snapshot) {
                    applyDetail(fresh, previous = cached.first.snapshot.detail)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error is SiteException.AuthRequired) showLoadFailure(error)
                else RavenLog.w("GalleryDetail", "Keeping snapshot after refresh failed (${error.javaClass.simpleName})")
            }
            return
        }
        try {
            val loaded = withContext(dispatchers.io) { fetchDetail(siteId, forceRefresh) }
            currentCoroutineContext().ensureActive()
            applyDetail(loaded)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // A replaced request may still fail if its source finishes after cancellation.
            currentCoroutineContext().ensureActive()
            showLoadFailure(error)
        }
    }

    private suspend fun fetchCachedDetail(siteId: SiteId): Pair<LoadedDetail, Boolean>? {
        val hit = pageLoader.peekCachedDetail(siteId, route.mediaId, route.url) ?: return null
        return projectLoadedDetail(siteId, hit.snapshot) to hit.isFresh
    }

    private suspend fun fetchDetail(siteId: SiteId, forceRefresh: Boolean): LoadedDetail {
        val snapshot = pageLoader.loadDetail(
            siteId = siteId,
            mediaId = route.mediaId,
            url = route.url,
            offlineOnly = route.offlineOnly,
            forceRefresh = forceRefresh,
        )
        return projectLoadedDetail(siteId, snapshot)
    }

    private suspend fun projectLoadedDetail(siteId: SiteId, snapshot: OfflineGallerySnapshot): LoadedDetail {
        val sizeLabel = localSizeLabel(siteId)
        val resolvedId = snapshot.detail.item.id.ifBlank { route.mediaId }
        val kind = favoriteKindOf(snapshot.detail.item.kind)
        val isFavorite = readerResult { favorites.isFavorite(siteId, kind, resolvedId) }
            .getOrDefault(state.value.isFavorite)
        return LoadedDetail(snapshot, resolvedId, sizeLabel ?: snapshot.detail.fileSizeLabel, isFavorite)
    }

    private fun localSizeLabel(siteId: SiteId): String? {
        if (!siteId.isLocal) return null
        val bookId = LocalLibraryImporter.parseLocalBookId(route.url) ?: route.mediaId
        val book = localLibraryImporter.getBook(bookId) ?: return null
        return formatByteSize(book.bytes)
    }

    private fun applyDetail(loaded: LoadedDetail, previous: GalleryDetail? = null) {
        val (snapshot, resolvedId, sizeLabel, isFavorite) = loaded
        val detail = snapshot.detail
        personal.setActiveMediaId(resolvedId)
        personal.cacheDetailTags(detail)
        val changed = detail != previous
        if (changed) similar.resetFor(detail)
        state.update {
            it.copy(
                isLoading = false,
                detail = detail,
                workSeriesId = chapters.resolveWorkSeriesId(detail),
                relatedItems = if (changed) similar.rank(detail, similar.candidates(detail)) else it.relatedItems,
                downloadedPages = snapshot.downloadedPages,
                isOfflineComplete = snapshot.isComplete,
                sourceRoot = snapshot.sourceRoot,
                localSizeLabel = sizeLabel,
                isFavorite = isFavorite,
                authRequired = false,
                authMessage = null,
                challengeRequired = false,
                errorMessage = null,
            )
        }
        if (changed && !route.offlineOnly) {
            similar.refresh(detail, resolvedId)
            if (previous == null) chapters.autoResume(detail)
        }
    }

    private fun showLoadFailure(error: Throwable) {
        if (error is SiteException.AuthRequired) {
            showAuthRequired(
                error.message.takeIf(String::isNotBlank) ?: descriptor?.accessNote
                    ?: "该站点需要有效登录会话后才能查看图集详情。",
            )
            return
        }
        val message = error.message?.takeIf(String::isNotBlank) ?: "图集详情加载失败"
        state.update {
            it.copy(
                isLoading = false,
                challengeRequired = error is SiteException.Forbidden && error.isChallenge,
                errorMessage = message,
            )
        }
        if (state.value.detail != null) snackbar(message)
    }

    private fun showAuthRequired(message: String) {
        state.update {
            it.copy(
                isLoading = false,
                authRequired = true,
                authMessage = message,
                challengeRequired = false,
                errorMessage = null,
            )
        }
    }

    private data class LoadedDetail(
        val snapshot: OfflineGallerySnapshot,
        val resolvedId: String,
        val sizeLabel: String?,
        val isFavorite: Boolean,
    )
}
