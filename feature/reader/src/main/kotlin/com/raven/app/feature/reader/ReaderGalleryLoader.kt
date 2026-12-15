package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [ReaderGalleryLoader] 的仓储与运行时依赖。 */
internal data class ReaderGalleryLoaderDependencies(
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val route: RavenRoute.Reader,
    val plugin: SitePlugin?,
    val isInvalidSiteId: Boolean,
    val initialState: ReaderUiState,
    val pageLoader: ReaderPageLoader,
    val handoff: ReaderChapterHandoff,
    val historyRepository: HistoryRepository,
)

/** [ReaderGalleryLoader] 与阅读会话协作对象之间的绑定。 */
internal data class ReaderGalleryLoaderBindings(
    val preferences: ReaderPreferenceController,
    val chapters: ReaderSerialChapterController,
    val progressStore: ReaderProgressStore,
    val pageBuffer: ReaderPageBufferController,
    val sharedAspectRatios: MutableMap<Int, Float>,
    val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    val emitEvent: suspend (ReaderEvent) -> Unit,
    val onRatiosSeeded: () -> Unit = {},
)

/**
 * Loads the primary gallery and restores its initial page, settings and chapter list.
 *
 * [load] only sequences the phases (loading state -> invalid-site guard -> auth gate -> snapshot
 * application -> failure mapping); each phase lives in its own method so no branch chain grows here.
 */
internal class ReaderGalleryLoader(
    dependencies: ReaderGalleryLoaderDependencies,
    bindings: ReaderGalleryLoaderBindings,
) {
    private val scope = dependencies.scope
    private val dispatchers = dependencies.dispatchers
    private val route = dependencies.route
    private val plugin = dependencies.plugin
    private val isInvalidSiteId = dependencies.isInvalidSiteId
    private val pageLoader = dependencies.pageLoader
    private val handoff = dependencies.handoff
    private val historyRepository = dependencies.historyRepository
    private val preferences = bindings.preferences
    private val chapters = bindings.chapters
    private val progressStore = bindings.progressStore
    private val pageBuffer = bindings.pageBuffer
    private val sharedAspectRatios = bindings.sharedAspectRatios
    private val update = bindings.update
    private val emitEvent = bindings.emitEvent
    private val onRatiosSeeded = bindings.onRatiosSeeded

    private val siteId = dependencies.initialState.siteId
    private val mediaId = dependencies.initialState.mediaId
    private val url = dependencies.initialState.url
    private val offlineOnly = dependencies.initialState.offlineOnly
    private val supportsOriginalImages = dependencies.initialState.supportsOriginalImages
    private val descriptor = plugin?.descriptor
    private var loadJob: Job? = null

    fun load(forceRefresh: Boolean, spreadAnchor: Int? = null) {
        if (!forceRefresh && loadJob?.isActive == true) return
        loadJob?.cancel()
        chapters.resetForReload()
        loadJob = scope.launch(dispatchers.main) {
            applyLoadingState()
            if (isInvalidSiteId) {
                failInvalidSite()
                return@launch
            }
            if (blocksOnAuthGate()) return@launch
            try {
                applyLoadedSnapshot(forceRefresh = forceRefresh, spreadAnchor = spreadAnchor)
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: SiteException.AuthRequired) {
                failAuthRequired(auth)
            } catch (error: Throwable) {
                failLoad(error)
            }
        }
    }

    private fun applyLoadingState() {
        update {
            it.copy(
                isLoading = true,
                errorMessage = null,
                authRequired = false,
                authMessage = null,
                challengeRequired = false,
            )
        }
    }

    private fun failInvalidSite() {
        update {
            it.copy(
                isLoading = false,
                errorMessage = "无效的站点标识：${route.siteId}",
            )
        }
    }

    /** Pre-check auth gate when opening online from an auth-gated site; true means "stop here". */
    private suspend fun blocksOnAuthGate(): Boolean {
        val currentPlugin = plugin ?: return false
        if (offlineOnly || siteId.isLocal || !currentPlugin.authProvider.requiresAuthGate) return false
        val authState = readerResult {
            withContext(dispatchers.io) { currentPlugin.authProvider.currentAuthState() }
        }.getOrNull()
        if (authState?.isAuthenticated == true) return false
        val accessNote = descriptor?.accessNote
        update {
            it.copy(
                isLoading = false,
                authRequired = true,
                authMessage = accessNote?.takeIf(String::isNotBlank)
                    ?: "阅读 ${it.siteDisplayName} 图集需要先完成账号登录或导入 Cookie。",
            )
        }
        return true
    }

    private suspend fun applyLoadedSnapshot(forceRefresh: Boolean, spreadAnchor: Int?) {
        val effectivePrefs = preferences.currentEffective()
        val prepared = handoff.take(route).takeUnless { forceRefresh }
        val snapshot = prepared?.snapshot ?: withContext(dispatchers.io) {
            pageLoader.loadDetail(siteId = siteId, mediaId = mediaId, url = url, offlineOnly = offlineOnly)
        }
        val detail = snapshot.detail
        if (!offlineOnly) detail.item.chapterRestriction?.let { message ->
            progressStore.cancel()
            pageBuffer.close()
            update {
                it.copy(isLoading = false, detail = null, pageNumbers = emptyList(), totalPages = 0, errorMessage = message)
            }
            return
        }
        if (!offlineOnly && detail.item.extra["missingChapterId"] == mediaId && !detail.chaptersUrl.isNullOrBlank()) {
            update { it.copy(isLoading = false, detail = null, errorMessage = "该章已不在目录中，请重新选择章节") }
            emitEvent(ReaderEvent.OpenDirectory(detail.item))
            return
        }
        chapters.onDetailLoaded(detail)
        val savedProgress = historyRepository.getReadingProgress(siteId, mediaId)?.takeUnless {
            detail.item.kind.isSerialComic && chapters.seriesFor(detail)?.seriesId == mediaId
        }
        val totalPages = detail.pageCount.coerceAtLeast(detail.pages.size).coerceAtLeast(1)
        val pageNumbers = resolvePageNumbers(snapshot, totalPages)
        seedAspectRatios(detail)
        val start = resolveStartPosition(prepared, spreadAnchor, pageNumbers, effectivePrefs, savedProgress)
        val currentSettings = preferences.initialAppSettings()
        currentCoroutineContext().ensureActive()
        val preferOriginal = supportsOriginalImages && effectivePrefs.preferOriginalImages
        applyLoadedDetail(
            detail = detail,
            pageNumbers = pageNumbers,
            totalPages = totalPages,
            sourceRoot = snapshot.sourceRoot,
            start = start,
            effectivePrefs = effectivePrefs,
            currentSettings = currentSettings,
        )

        pageBuffer.rebuild(
            detail = detail,
            pageNumbers = pageNumbers,
            sourceRoot = snapshot.sourceRoot,
            preferOriginal = preferOriginal,
            preparedPageLinks = prepared?.takeIf { it.preferOriginal == preferOriginal }?.pageLinks.orEmpty(),
        )

        emitEvent(ReaderEvent.ScrollToPage(page = start.page, scrollOffsetPx = start.offsetPx))
        progressStore.schedule(page = start.page, scrollOffsetPx = start.offsetPx)
        if (sharedAspectRatios.isNotEmpty()) onRatiosSeeded()
        chapters.prepare(detail, prepared?.catalog)
    }

    /** Offline partial galleries expose only the pages that finished downloading. */
    private fun resolvePageNumbers(snapshot: OfflineGallerySnapshot, totalPages: Int): List<Int> {
        val offlinePartial = offlineOnly && !siteId.isLocal &&
            snapshot.downloadedPages.isNotEmpty() && !snapshot.isComplete
        return if (offlinePartial) {
            snapshot.downloadedPages.distinct().sorted()
        } else {
            (1..totalPages).toList()
        }
    }

    private fun seedAspectRatios(detail: GalleryDetail) {
        for (page in detail.pages) {
            val width = page.width
            val height = page.height
            if (width != null && height != null && width > 0 && height > 0) {
                sharedAspectRatios.putIfAbsent(page.index, width.toFloat() / height.toFloat())
            }
        }
    }

    private fun resolveStartPosition(
        prepared: PreparedReaderChapter?,
        spreadAnchor: Int?,
        pageNumbers: List<Int>,
        effectivePrefs: ReaderPreferences,
        savedProgress: ReadingProgress?,
    ): StartPosition {
        val page = when {
            spreadAnchor != null -> nearestPageIn(pageNumbers, spreadAnchor)
            prepared != null -> pageNumbers.first()
            else -> resolveInitialPage(
                requestedStartPage = route.startPage,
                pageNumbers = pageNumbers,
                startPosition = effectivePrefs.startPosition,
                savedProgress = savedProgress,
            )
        }
        val resumesStrip = prepared == null &&
            savedProgress != null &&
            savedProgress.currentPage == page &&
            effectivePrefs.mode == ReaderMode.STRIP
        val offset = if (resumesStrip) savedProgress.scrollOffsetPx.coerceAtLeast(0) else 0
        return StartPosition(page = page, offsetPx = offset)
    }

    private fun applyLoadedDetail(
        detail: GalleryDetail,
        pageNumbers: List<Int>,
        totalPages: Int,
        sourceRoot: String,
        start: StartPosition,
        effectivePrefs: ReaderPreferences,
        currentSettings: AppSettings?,
    ) {
        update {
            it.copy(
                isLoading = false,
                detail = detail,
                pageNumbers = pageNumbers,
                totalPages = totalPages,
                sourceRoot = sourceRoot,
                currentPage = start.page,
                stripScrollOffsetPx = start.offsetPx,
                pendingStripRestoreOffsetPx = start.offsetPx.takeIf { offset -> offset > 0 },
                pageAspectRatios = sharedAspectRatios.toMap(),
                pageTrims = emptyMap(),
                preferences = effectivePrefs,
                showStatusBar = currentSettings?.readerShowStatusBar ?: it.showStatusBar,
                tapZonesEnabled = currentSettings?.readerTapZonesEnabled ?: it.tapZonesEnabled,
                autoSplitWidePages = currentSettings?.readerAutoSplitWidePages ?: it.autoSplitWidePages,
                errorMessage = null,
                authRequired = false,
                challengeRequired = false,
            )
        }
    }

    private fun failAuthRequired(auth: SiteException.AuthRequired) {
        update {
            it.copy(
                isLoading = false,
                authRequired = true,
                authMessage = auth.message.takeIf(String::isNotBlank)
                    ?: descriptor?.accessNote
                    ?: "该站点需要有效登录会话后才能阅读。",
                challengeRequired = false,
            )
        }
    }

    private fun failLoad(error: Throwable) {
        val isChallenge = error is SiteException.Forbidden && error.isChallenge
        update {
            it.copy(
                isLoading = false,
                challengeRequired = isChallenge,
                errorMessage = error.message?.takeIf(String::isNotBlank) ?: "图集加载失败",
            )
        }
    }

    private class StartPosition(val page: Int, val offsetPx: Int)
}
