package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.unfollowSeries

/**
 * Chapter list loading for serial comics on the gallery detail page: manual refresh, initial
 * auto-resume to the newest unfinished chapter, work-series identity, and series follow toggling.
 *
 * Extracted from [GalleryDetailViewModel]; the ViewModel keeps thin delegates so its public API
 * and call sites stay unchanged.
 */
internal class GalleryChapterController(
    private val siteId: SiteId,
    private val mediaId: String,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val pageLoader: ReaderPageLoader,
    private val history: HistoryRepository,
    private val favorites: FavoriteRepository,
    private val subscriptions: SubscriptionRepository,
    private val preferences: com.raven.app.core.database.repository.PreferencesRepository,
    private val downloadsGateway: GalleryDownloadGateway,
    private val plugin: () -> SitePlugin?,
    private val state: () -> GalleryDetailUiState,
    private val update: ((GalleryDetailUiState) -> GalleryDetailUiState) -> Unit,
    private val snackbar: (String) -> Unit,
    private val setActiveMediaId: (String) -> Unit,
    private val onChapterResumed: (detail: GalleryDetail, resolvedId: String) -> Unit = { _, _ -> },
) {
    val batchDownloads = ChapterBatchDownloader(scope, dispatchers, downloadsGateway, state, snackbar)

    private var chaptersJob: Job? = null
    private var autoResumeJob: Job? = null
    private var resumeApplied: Boolean = false

    fun cancelLoading() {
        if (autoResumeJob?.isActive == true) resumeApplied = false
        chaptersJob?.cancel()
        update { it.copy(chaptersLoading = false) }
    }

    /** 手动刷新章节列表（详情页「选集」面板打开时调用）。 */
    fun refreshChapters() {
        val detail = state().detail ?: return
        if (state().chaptersLoading) return
        chaptersJob?.cancel()
        chaptersJob = scope.launch(dispatchers.main) { loadChapters(detail) }
    }

    /**
     * 连载漫画：自动载入章节列表，并在存在历史记录时切换到最近阅读的章节；
     * 没有历史则停留在插件默认的第一章。
     */
    fun autoResume(detail: GalleryDetail) {
        if (resumeApplied) return
        resumeApplied = true
        if (detail.chaptersUrl.isNullOrBlank()) return
        chaptersJob?.cancel()
        chaptersJob = scope.launch(dispatchers.main) {
            val chapters = loadChapters(detail) ?: return@launch
            // Explicit chapter selections must never be replaced by an older reading-history entry.
            if (!isSeriesRootEntry(detail) || chapters.size <= 1) return@launch
            val chapterIds = chapters.mapTo(HashSet()) { it.id }
            val readingHistory = readerResult {
                history.observeReadingProgressBySite(siteId).first()
            }.getOrElse { emptyList() }
            val candidates = readingHistory.filter {
                (it.mediaId == detail.item.id || it.mediaId in chapterIds) && it.currentPage > 0
            }
            // Prefer the newest unfinished chapter; a finished chapter is only a fallback.
            val resume = candidates.firstOrNull { !it.completed } ?: candidates.firstOrNull() ?: return@launch
            val chapter = chapters.firstOrNull { it.id == resume.mediaId } ?: return@launch
            if (chapter.id == detail.item.id) return@launch
            val snapshot = try {
                withContext(dispatchers.io) { pageLoader.loadDetail(siteId, chapter.id, chapter.url, offlineOnly = false) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                snackbar(error.message?.takeIf(String::isNotBlank) ?: "历史续读章节加载失败，请手动选话")
                return@launch
            }
            val resumedId = snapshot.detail.item.id.ifBlank { chapter.id }
            val resumedFav = readerResult {
                favorites.isFavorite(siteId, favoriteKindOf(snapshot.detail.item.kind), resumedId)
            }.getOrDefault(state().isFavorite)
            withContext(dispatchers.main) {
                if (state().detail !== detail) return@withContext
                setActiveMediaId(resumedId)
                update {
                    it.copy(
                        detail = snapshot.detail,
                        downloadedPages = snapshot.downloadedPages,
                        isOfflineComplete = snapshot.isComplete,
                        sourceRoot = snapshot.sourceRoot,
                        isFavorite = resumedFav,
                        workSeriesId = resolveWorkSeriesId(snapshot.detail),
                        readingProgress = it.readingProgressByMediaId[chapter.id],
                        localSizeLabel = snapshot.detail.fileSizeLabel,
                        relatedItems = snapshot.detail.related,
                    )
                }
                onChapterResumed(snapshot.detail, resumedId)
            }
        }.also { autoResumeJob = it }
    }

    private suspend fun loadChapters(detail: GalleryDetail): List<MediaItem>? {
        update { it.copy(chaptersLoading = true, chaptersError = null) }
        val result = readerResult { withContext(dispatchers.io) { fetchChapters(detail) } }
        val chapters = result.getOrNull()
        update {
            it.copy(
                chaptersLoading = false,
                chapters = chapters ?: it.chapters,
                chaptersError = if (chapters == null) {
                    result.exceptionOrNull()?.message?.takeIf(String::isNotBlank) ?: "章节列表加载失败"
                } else {
                    "没有可用章节".takeIf { chapters.isEmpty() }
                },
            )
        }
        return chapters
    }

    /** Work identity shared by every chapter row of the same serial comic. */
    fun resolveWorkSeriesId(detail: GalleryDetail): String? {
        val extras = detail.item.extra
        // Only serial comics group chapters; photo sets and one-shot comics keep their own id.
        val isSerialWork = detail.item.kind.isSerialComic || extras["comicId"]?.isNotBlank() == true
        if (!isSerialWork) return null
        val explicit = listOf("comicId", "seriesId", "albumId")
            .firstNotNullOfOrNull { key -> extras[key]?.trim()?.takeIf(String::isNotBlank) }
        if (explicit != null) return explicit
        return detail.item.id.substringBefore(':').takeIf { detail.item.id.contains(':') && it.isNotBlank() }
    }

    fun toggleSeriesFollow() {
        if (state().seriesFollowInProgress) return
        val detail = state().detail ?: return
        val seriesSource = plugin()?.seriesSource ?: return
        val seriesId = detail.item.extra["comicId"]?.takeIf { it.isNotBlank() }
            ?: detail.item.id.substringBefore(':').takeIf { it.isNotBlank() }
            ?: return
        val seriesUrl = detail.chaptersUrl?.substringBefore('#')?.takeIf { it.isNotBlank() }
            ?: detail.item.url.substringBefore("/chapter/").trimEnd('/')
        val seriesTitle = detail.item.title.substringBefore(" · ").ifBlank { detail.item.title }
        val currentlyFollowed = state().isSeriesFollowed
        update { it.copy(seriesFollowInProgress = true) }
        scope.launch(dispatchers.io) {
            try {
                if (currentlyFollowed) {
                    subscriptions.unfollowSeries(siteId, seriesId)
                } else {
                    val chapters = seriesSource.loadChapters(seriesId)
                    val autoDownload = preferences.playback.observeEffectivePlaybackPreferences(siteId).first().autoDownload
                    subscriptions.followSeries(
                        SeriesFollow(
                            siteId = siteId,
                            seriesId = seriesId,
                            title = seriesTitle,
                            url = seriesUrl,
                            autoDownload = autoDownload,
                        ),
                        chapters,
                    )
                }
                update { it.copy(isSeriesFollowed = !currentlyFollowed, seriesFollowInProgress = false) }
            } catch (ce: CancellationException) {
                update { it.copy(seriesFollowInProgress = false) }
                throw ce
            } catch (error: Throwable) {
                update {
                    it.copy(
                        seriesFollowInProgress = false,
                        snackbarMessage = error.message?.takeIf(String::isNotBlank) ?: "作品追更失败",
                    )
                }
            }
        }
    }

    private suspend fun fetchChapters(detail: GalleryDetail): List<MediaItem> {
        if (detail.chaptersUrl.isNullOrBlank()) return emptyList()
        val feed = siteRegistry.get(siteId)?.feedSource ?: return emptyList()
        val comicId = detail.item.extra["comicId"]?.takeIf { it.isNotBlank() }
            ?: detail.item.id.substringBefore(':')
        if (comicId.isBlank()) return emptyList()
        val chapters = feed.loadFeed(
            FeedRequest(siteId = siteId, section = "chapters", category = comicId, page = 1),
        ).items
        if (chapters.isNotEmpty()) {
            val title = if (detail.item.id == comicId) detail.item.title else detail.item.title.substringBefore(" · ", "")
            history.linkReadingChapters(
                siteId, comicId, title.takeIf { it.isNotBlank() }, detail.chaptersUrl?.substringBefore('#'),
                chapters.map { it.id } + comicId,
            )
        }
        return chapters
    }

    private fun isSeriesRootEntry(detail: GalleryDetail): Boolean {
        val comicId = detail.item.extra["comicId"]?.takeIf { it.isNotBlank() }
        if (comicId != null) {
            return mediaId == comicId && detail.item.id == comicId
        }
        val chaptersBaseUrl = detail.chaptersUrl
            ?.substringBefore('#')
            ?.trimEnd('/')
            ?: return false
        return mediaId == detail.item.id && chaptersBaseUrl == detail.item.url.trimEnd('/')
    }
}
