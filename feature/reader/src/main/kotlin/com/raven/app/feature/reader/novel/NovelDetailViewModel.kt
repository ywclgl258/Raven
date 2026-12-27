package com.raven.app.feature.reader.novel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.storage.DetailCacheAccess
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.reader.readerWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NovelDetailUiState(
    val isLoading: Boolean = true,
    val offlineCopyDeleted: Boolean = false,
    val detail: NovelDetail? = null,
    val errorMessage: String? = null,
    val isFavorite: Boolean = false,
    val supportsTagAndAuthorBrowse: Boolean = false,
    val history: ReadingProgress? = null,
    val cachedChapterIds: Set<String> = emptySet(),
    val chapterProgress: Map<String, NovelChapterProgress> = emptyMap(),
    val loadingVolumeIds: Set<String> = emptySet(),
    val volumeErrors: Map<String, String> = emptyMap(),
    val isOrderReversed: Boolean = false,
    val cachingLabel: String? = null,
    val actionMessage: String? = null,
    val offlineOnly: Boolean = false,
    val completedDownload: DownloadItem? = null,
) {
    private val historyChapterId = history?.let { record ->
        record.seriesId?.let { id -> record.mediaId.takeIf { it.startsWith("$id:") }?.removePrefix("$id:") }
    }
    val resumeChapter: NovelChapterRef? = detail?.findResumeChapter(historyChapterId, history?.url)
    val resumeVolumeIndex: Int = resolveVolumeIndexForChapter(detail?.volumes.orEmpty(), resumeChapter?.id ?: historyChapterId)
}

class NovelDetailViewModel(
    internal val route: RavenRoute.NovelDetail,
    internal val siteRegistry: SiteRegistry,
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
    internal val novelChapterCache: NovelChapterCache,
    internal val dispatchers: AppDispatchers,
    private val downloadCoordinator: com.raven.app.core.media.download.DownloadCoordinator? = null,
    private val localLibraryImporter: com.raven.app.core.media.storage.LocalLibraryImporter? = null,
    private val localNovelStore: com.raven.app.core.media.storage.LocalNovelStore? = null,
    internal val cachePolicy: NovelDetailCachePolicy = NovelDetailCachePolicy(),
) : ViewModel() {
    private fun localNovelSource(): com.raven.app.core.sitespi.NovelSource? =
        localNovelStore?.asSource(route.mediaId) ?: localLibraryImporter?.localNovelSource(route.mediaId)

    internal val siteId = SiteId.of(route.siteId)
    val placeholderItem: MediaItem? = if (route.title.isBlank() && route.coverUrl.isBlank()) {
        null
    } else {
        MediaItem(
            siteId = siteId,
            id = route.mediaId,
            url = route.url,
            kind = MediaKind.NOVEL,
            title = route.title,
            coverUrl = route.coverUrl,
        )
    }
    internal val work = siteRegistry.get(siteId).readerWork(viewModelScope, route.url, dispatchers)
    internal val _uiState = MutableStateFlow(NovelDetailUiState())
    val uiState: StateFlow<NovelDetailUiState> = _uiState.asStateFlow()
    internal var cacheJob: Job? = null
    private var loadJob: Job? = null
    private var localStateJob: Job? = null
    internal var detailAccess: DetailCacheAccess? = null
        private set
    private val volumeLoadJobs = mutableMapOf<String, Job>()

    init {
        load()
        observeFavorite()
        observeProgress()
        showNotice(route.notice)
        if (downloadCoordinator != null && !siteId.isLocal) {
            viewModelScope.launch {
                downloadCoordinator.observeCompletedFile(siteId, route.mediaId, DownloadKind.NOVEL).collect { item ->
                    val previous = _uiState.value.completedDownload
                    _uiState.update { it.copy(completedDownload = item) }
                    if (previous != item) refreshLocalState()
                }
            }
        }
    }

    fun load() = load(forceRefresh = false)

    fun load(forceRefresh: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.detail == null, errorMessage = null, volumeErrors = emptyMap()) }
            try {
                val plugin = if (route.offlineOnly || siteId.isLocal) null else siteRegistry.get(siteId)
                val canBrowse = plugin != null &&
                    (plugin.searchSource != null || plugin.descriptor.hasCapability(SiteCapability.SEARCH))
                val ctx = plugin?.takeIf { route.url.isNotBlank() }?.let { resolveNovelCacheContext(it) }
                detailAccess = ctx
                if (!forceRefresh && ctx != null) {
                    val now = cachePolicy.clockMs()
                    val cached = withContext(dispatchers.io) {
                        novelChapterCache.readDetailSnapshot(
                            siteId = siteId,
                            novelId = route.mediaId,
                            url = route.url,
                            authEpoch = ctx.authEpoch,
                            pluginVersion = ctx.pluginVersion,
                            incognito = ctx.incognito,
                            allowDisk = ctx.allowDisk,
                            nowMs = now,
                        )
                    }
                    if (cached != null) {
                        _uiState.update { state ->
                            state.copy(
                                isLoading = false,
                                detail = cached.detail,
                                supportsTagAndAuthorBrowse = canBrowse,
                                offlineOnly = false,
                            )
                        }
                        refreshLocalState()
                        ensureVolumeLoaded(_uiState.value.resumeVolumeIndex)
                        if (now - cached.savedAtMs <= NOVEL_DETAIL_FRESH_TTL_MS) return@launch
                        val source = plugin.novelSource ?: return@launch
                        val fresh = withContext(dispatchers.io) { source.loadNovelDetail(route.url) }
                        val merged = mergePreservedLazyVolumes(_uiState.value.detail ?: cached.detail, fresh)
                        _uiState.update { it.copy(detail = merged, supportsTagAndAuthorBrowse = canBrowse) }
                        persistNovelDetailSnapshot(merged, plugin)
                        ensureVolumeLoaded(_uiState.value.resumeVolumeIndex)
                        return@launch
                    }
                }
                val (detail, fromRemote) = if (route.offlineOnly) {
                    val offline = withContext(dispatchers.io) { loadOfflineDetail() } ?: error("该作品尚无完整离线下载")
                    offline to false
                } else {
                    loadRemoteOrOfflineDetail()
                }
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        detail = detail,
                        supportsTagAndAuthorBrowse = canBrowse,
                        offlineOnly = route.offlineOnly,
                    )
                }
                if (fromRemote) persistNovelDetailSnapshot(detail, plugin)
                refreshLocalState()
                if (!route.offlineOnly) ensureVolumeLoaded(_uiState.value.resumeVolumeIndex)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = error.message?.takeIf(String::isNotBlank) ?: "轻小说详情加载失败")
                }
            }
        }
    }

    private suspend fun loadRemoteOrOfflineDetail(): Pair<NovelDetail, Boolean> {
        val plugin = if (siteId.isLocal) null else siteRegistry.get(siteId) ?: error("站点不可用：${route.siteId}")
        val source = if (siteId.isLocal) {
            localNovelSource() ?: error("本地小说不存在，请重新导入")
        } else {
            plugin?.novelSource ?: error("站点 ${siteId.value} 不支持轻小说读取")
        }
        return try {
            withContext(dispatchers.io) { source.loadNovelDetail(route.url) } to !siteId.isLocal
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val offline = withContext(dispatchers.io) { loadOfflineDetail() } ?: throw error
            RavenLog.w("NovelDetailVM", "Using offline novel detail after remote failure", error)
            offline to false
        }
    }

    private suspend fun loadOfflineDetail(): NovelDetail? {
        val handle = downloadCoordinator?.findOfflineHandle(siteId, route.mediaId, MediaKind.NOVEL)
            as? OfflineMediaHandle.OfflineNovel ?: return null
        val cached = novelChapterCache.cachedChapterIds(siteId, route.mediaId).toList()
        return buildOfflineNovelDetail(route, siteId, handle.manifest, cached)
    }

    fun ensureVolumeLoaded(volumeIndex: Int) {
        if (route.offlineOnly) return
        val volume = _uiState.value.detail?.volumes?.getOrNull(volumeIndex) ?: return
        if (!volume.lazyChapters || volume.chapters.isNotEmpty() || volume.detailUrl.isBlank()) return
        val volKey = volume.id.ifBlank { volumeIndex.toString() }
        if (volumeLoadJobs[volKey]?.isActive == true) return
        _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds + volKey, volumeErrors = it.volumeErrors - volKey) }
        volumeLoadJobs[volKey] = viewModelScope.launch {
            try {
                val chapters = withContext(dispatchers.io) { fetchLazyVolumeChapters(siteRegistry, siteId, volume) }
                if (chapters.isEmpty()) error("原站暂未提供本卷目录")
                val updated = _uiState.updateAndGet { state ->
                    val cur = state.detail
                    val currentIndex = cur?.volumes?.indexOfFirst { it.id == volume.id && it.detailUrl == volume.detailUrl } ?: -1
                    state.copy(
                        detail = if (cur == null || currentIndex < 0) cur else
                            cur.copy(volumes = cur.volumes.withLoadedVolumeChapters(currentIndex, chapters)),
                        loadingVolumeIds = state.loadingVolumeIds - volKey,
                    )
                }
                updated.detail?.let { persistNovelDetailSnapshot(it, siteRegistry.get(siteId)) }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - volKey) }
                throw ce
            } catch (error: Throwable) {
                val msg = error.message?.takeIf(String::isNotBlank) ?: "分卷目录加载失败"
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - volKey, volumeErrors = it.volumeErrors + (volKey to msg)) }
            }
        }
    }

    fun refreshLocalState() {
        localStateJob?.cancel()
        localStateJob = viewModelScope.launch {
            val (cached, progress) = withContext(dispatchers.io) {
                novelChapterCache.cachedChapterIds(siteId, route.mediaId) to novelChapterCache.readProgressMap(siteId, route.mediaId)
            }
            _uiState.update { it.copy(cachedChapterIds = cached, chapterProgress = progress) }
        }
    }

    fun toggleOrder() = _uiState.update { it.copy(isOrderReversed = !it.isOrderReversed) }
    fun cacheVolume(volumeIndex: Int) = cacheIndices(listOf(volumeIndex))
    fun cacheAll() {
        val count = _uiState.value.detail?.volumes?.size ?: return
        cacheIndices((0 until count).toList())
    }

    private fun cacheIndices(volumeIndices: List<Int>) {
        if (route.offlineOnly) {
            _uiState.update { it.copy(actionMessage = "离线详情不会重新缓存章节") }
            return
        }
        cacheJob?.cancel()
        cacheJob = viewModelScope.launch {
            try {
                val source = if (siteId.isLocal) localNovelSource() else siteRegistry.require(siteId).novelSource
                if (source == null) error("无法读取轻小说章节")
                val chapters = resolveChaptersForCache(source, volumeIndices).distinctBy { it.id }
                if (chapters.isEmpty()) error("所选目录暂无可缓存的章节")
                val coordinator = downloadCoordinator?.takeIf { !siteId.isLocal }
                val pending = if (coordinator != null) {
                    withContext(dispatchers.io) {
                        val offline = coordinator.findOfflineHandle(siteId, route.mediaId, MediaKind.NOVEL)
                        chaptersForDownload(chapters, offline as? OfflineMediaHandle.OfflineNovel)
                    }
                } else {
                    chapters.filterNot { it.id in _uiState.value.cachedChapterIds }
                }
                if (pending.isEmpty()) {
                    _uiState.update { it.copy(actionMessage = "所选章节已全部缓存") }
                    return@launch
                }
                if (coordinator != null) {
                    val detail = _uiState.value.detail ?: error("无法读取小说详情")
                    val item = detail.item
                    val workTags = WorkTagSnapshot.distinctByIdentity(detail.tags + item.tags)
                    withContext(dispatchers.io) {
                        enqueueNovelDownload(
                            coordinator, siteId, route.mediaId, item.title, item.coverUrl, item.url, workTags, pending,
                            workAuthors = detail.authors.ifEmpty { listOfNotNull(item.author) },
                            workDescription = detail.description,
                        )
                    }
                    _uiState.update { it.copy(cachingLabel = null, actionMessage = "已加入离线下载 ${pending.size} 章，可在「资料库 · 下载」查看进度") }
                    return@launch
                }
                var successCount = 0
                pending.forEachIndexed { idx, chapter ->
                    _uiState.update { it.copy(cachingLabel = "正在缓存 ${idx + 1}/${pending.size}…") }
                    val content = withContext(dispatchers.io) {
                        suspendRunCatching { source.loadChapterContent(chapter.url) }
                            .onFailure { err -> RavenLog.w("NovelDetailVM", "Cache failed: ${chapter.id}", err) }
                            .getOrNull()
                    }
                    if (content != null) {
                        withContext(dispatchers.io) { novelChapterCache.writeChapter(content) }
                        successCount += 1
                        _uiState.update { it.copy(cachedChapterIds = it.cachedChapterIds + chapter.id) }
                    }
                }
                _uiState.update { it.copy(cachingLabel = null, actionMessage = "已完成缓存 $successCount/${pending.size} 章") }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update { it.copy(cachingLabel = null, actionMessage = error.message?.takeIf(String::isNotBlank) ?: "缓存失败") }
            } finally {
                _uiState.update { it.copy(cachingLabel = null) }
            }
        }
    }

    fun cancelCaching() {
        cacheJob?.cancel()
        cacheJob = null
        _uiState.update { it.copy(cachingLabel = null, actionMessage = "已停止缓存") }
    }

    fun deleteDownload(item: DownloadItem) {
        val coordinator = downloadCoordinator ?: return
        val state = uiState.value
        if (item != state.completedDownload || state.cachingLabel != null) return
        viewModelScope.launch {
            val removed = suspendRunCatching { coordinator.deleteCompleted(item) }.getOrElse {
                showNotice(it.message ?: "删除离线下载失败")
                return@launch
            }
            if (!removed) {
                showNotice("下载状态已变化，请重新确认")
                return@launch
            }
            if (route.offlineOnly) {
                _uiState.update { it.copy(detail = null, offlineCopyDeleted = true) }
            } else {
                refreshLocalState()
                showNotice("已删除离线下载")
            }
        }
    }

    fun clearCache() {
        cancelCaching()
        viewModelScope.launch {
            withContext(dispatchers.io) { novelChapterCache.clearNovelCache(siteId, route.mediaId) }
            refreshLocalState()
            showNotice("已清理本书缓存")
        }
    }

    fun clearMessage() = _uiState.update { it.copy(actionMessage = null) }

    /**
     * Re-show a navigation-supplied notice. A single-top NovelDetail destination keeps its
     * ViewModel, so a newly requested notice must be pushed in instead of only seeding [init].
     */
    fun showNotice(notice: String) {
        val message = notice.takeIf(String::isNotBlank) ?: return
        _uiState.update { it.copy(actionMessage = message) }
    }
    fun toggleFavorite() {
        val detail = _uiState.value.detail ?: return
        val item = detail.item
        val extra = WorkTagSnapshot.merge(
            tags = WorkTagSnapshot.distinctByIdentity(detail.tags + item.tags),
            authors = WorkTagSnapshot.authorTags(detail.authors, item.author),
        )
        viewModelScope.launch {
            val favorite = FavoriteItem(
                siteId = siteId, targetId = item.id, kind = FavoriteKind.NOVEL,
                title = item.title, url = item.url, coverUrl = item.coverUrl,
                addedAt = System.currentTimeMillis(),
                extra = extra,
            )
            withContext(dispatchers.io) { favoriteRepository.toggle(favorite) }
        }
    }

    private fun observeFavorite() = viewModelScope.launch {
        favoriteRepository.observeIsFavorite(siteId, FavoriteKind.NOVEL, route.mediaId)
            .collectLatest { fav -> _uiState.update { it.copy(isFavorite = fav) } }
    }

    private fun observeProgress() = viewModelScope.launch {
        historyRepository.observeReadingHistoryBySite(siteId).collectLatest { entries ->
            val latest = entries.firstOrNull { it.kind.isNovel && (it.seriesId == route.mediaId || it.mediaId == route.mediaId) }
            if (_uiState.value.history == latest) return@collectLatest
            _uiState.update { it.copy(history = latest) }
            ensureVolumeLoaded(_uiState.value.resumeVolumeIndex)
        }
    }
}
