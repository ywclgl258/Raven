package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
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

/** Loads the primary gallery and restores its initial page, settings and chapter list. */
internal class ReaderGalleryLoader(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val route: RavenRoute.Reader,
    private val plugin: SitePlugin?,
    private val isInvalidSiteId: Boolean,
    initialState: ReaderUiState,
    private val pageLoader: ReaderPageLoader,
    private val handoff: ReaderChapterHandoff,
    private val historyRepository: HistoryRepository,
    private val preferences: ReaderPreferenceController,
    private val chapters: ReaderSerialChapterController,
    private val progressStore: ReaderProgressStore,
    private val pageBuffer: ReaderPageBufferController,
    private val sharedAspectRatios: MutableMap<Int, Float>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val emitEvent: suspend (ReaderEvent) -> Unit,
    private val onRatiosSeeded: () -> Unit = {},
) {
    private val siteId = initialState.siteId
    private val mediaId = initialState.mediaId
    private val url = initialState.url
    private val offlineOnly = initialState.offlineOnly
    private val supportsOriginalImages = initialState.supportsOriginalImages
    private val descriptor = plugin?.descriptor
    private var loadJob: Job? = null

    fun load(forceRefresh: Boolean, spreadAnchor: Int? = null) {
        if (!forceRefresh && loadJob?.isActive == true) return
        loadJob?.cancel()
        chapters.resetForReload()
        loadJob = scope.launch(dispatchers.main) {
            update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    authRequired = false,
                    authMessage = null,
                    challengeRequired = false,
                )
            }

            if (isInvalidSiteId) {
                update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "无效的站点标识：${route.siteId}",
                    )
                }
                return@launch
            }

            // Pre-check auth gate when opening online from an auth-gated site.
            val currentPlugin = plugin
            if (!offlineOnly && !siteId.isLocal && currentPlugin != null && currentPlugin.authProvider.requiresAuthGate) {
                val authState = readerResult {
                    withContext(dispatchers.io) { currentPlugin.authProvider.currentAuthState() }
                }.getOrNull()
                if (authState?.isAuthenticated != true) {
                    val accessNote = descriptor?.accessNote
                    update {
                        it.copy(
                            isLoading = false,
                            authRequired = true,
                            authMessage = accessNote?.takeIf(String::isNotBlank)
                                ?: "阅读 ${it.siteDisplayName} 图集需要先完成账号登录或导入 Cookie。",
                        )
                    }
                    return@launch
                }
            }

            try {
                val effectivePrefs = preferences.currentEffective()
                val savedProgress = historyRepository.getReadingProgress(siteId, mediaId)
                val prepared = handoff.take(route).takeUnless { forceRefresh }
                val snapshot = prepared?.snapshot ?: withContext(dispatchers.io) {
                    pageLoader.loadDetail(siteId = siteId, mediaId = mediaId, url = url, offlineOnly = offlineOnly)
                }
                val detail = snapshot.detail
                chapters.onDetailLoaded(detail)
                val totalPages = detail.pageCount.coerceAtLeast(detail.pages.size).coerceAtLeast(1)
                val pageNumbers = if (offlineOnly && !siteId.isLocal && snapshot.downloadedPages.isNotEmpty() && !snapshot.isComplete) {
                    snapshot.downloadedPages.distinct().sorted()
                } else {
                    (1..totalPages).toList()
                }

                // Seed aspect ratios from page metadata whenever available.
                for (page in detail.pages) {
                    val w = page.width
                    val h = page.height
                    if (w != null && h != null && w > 0 && h > 0) {
                        sharedAspectRatios.putIfAbsent(page.index, w.toFloat() / h.toFloat())
                    }
                }

                val initialPage = when {
                    spreadAnchor != null -> nearestPageIn(pageNumbers, spreadAnchor)
                    prepared != null -> pageNumbers.first()
                    else -> resolveInitialPage(
                        requestedStartPage = route.startPage,
                        pageNumbers = pageNumbers,
                        startPosition = effectivePrefs.startPosition,
                        savedProgress = savedProgress,
                    )
                }
                val initialOffset = if (
                    prepared == null &&
                    savedProgress != null &&
                    savedProgress.currentPage == initialPage &&
                    effectivePrefs.mode == ReaderMode.STRIP
                ) {
                    savedProgress.scrollOffsetPx.coerceAtLeast(0)
                } else {
                    0
                }

                val currentSettings = preferences.initialAppSettings()
                currentCoroutineContext().ensureActive()
                val preferOriginal = supportsOriginalImages && effectivePrefs.preferOriginalImages
                update {
                    it.copy(
                        isLoading = false,
                        detail = detail,
                        pageNumbers = pageNumbers,
                        totalPages = totalPages,
                        sourceRoot = snapshot.sourceRoot,
                        currentPage = initialPage,
                        stripScrollOffsetPx = initialOffset,
                        pendingStripRestoreOffsetPx = initialOffset.takeIf { off -> off > 0 },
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

                pageBuffer.rebuild(
                    detail = detail,
                    pageNumbers = pageNumbers,
                    sourceRoot = snapshot.sourceRoot,
                    preferOriginal = preferOriginal,
                    preparedPageLinks = prepared?.takeIf { it.preferOriginal == preferOriginal }?.pageLinks.orEmpty(),
                )

                emitEvent(ReaderEvent.ScrollToPage(page = initialPage, scrollOffsetPx = initialOffset))
                progressStore.schedule(page = initialPage, scrollOffsetPx = initialOffset)
                if (sharedAspectRatios.isNotEmpty()) onRatiosSeeded()
                chapters.prepare(detail, prepared?.catalog)
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: SiteException.AuthRequired) {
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
            } catch (error: Throwable) {
                val isChallenge = error is SiteException.Forbidden && error.isChallenge
                update {
                    it.copy(
                        isLoading = false,
                        challengeRequired = isChallenge,
                        errorMessage = error.message?.takeIf(String::isNotBlank) ?: "图集加载失败",
                    )
                }
            }
        }
    }
}
