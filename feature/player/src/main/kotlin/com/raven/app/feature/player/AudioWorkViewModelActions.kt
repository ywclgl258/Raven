package com.raven.app.feature.player

import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.media.storage.DetailCacheAccess
import com.raven.app.core.media.storage.resolveDetailCacheAccess
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AudioWorkViewModel.loadContent(forceRefresh: Boolean = false) {
    loadJob?.cancel()
    loadJob = viewModelScope.launch {
        try {
            if (privateLibrary?.current()?.allowsMedia(siteId, route.mediaId) == false) {
                contentState.value = AudioWorkUiState(
                    route = maskedRoute, isLoading = false, loadError = "请先解锁私密空间后查看该音声作品",
                )
                return@launch
            }
            contentState.update { it.copy(route = route, isLoading = true, loadError = null) }
            val plugin = siteRegistry.get(siteId)
            launch(dispatchers.io) {
                val layout = plugin?.workFeatures()?.layout
                if (layout != null) contentState.update { it.copy(workLayout = layout) }
            }
            val cache = detailCache
            val eligibility = if (cache != null && !route.offlineOnly && !siteId.isLocal && route.url.isNotBlank()) {
                audioCacheAccess()
            } else null
            if (!forceRefresh && cache != null && eligibility != null) {
                val hit = withContext(dispatchers.io) {
                    cache.read(
                        siteId = siteId,
                        url = route.url,
                        authEpoch = eligibility.authEpoch,
                        pluginVersion = eligibility.pluginVersion,
                        incognito = eligibility.incognito,
                        allowDisk = eligibility.allowDisk,
                    )
                }
                when (hit) {
                    is WorkDetailCache.Hit.StreamFresh -> {
                        val detail = withContext(dispatchers.io) { libraryDownload.offlineDetail(hit.detail, siteId) }
                        publishLoadedAudioDetail(detail)
                        return@launch
                    }
                    is WorkDetailCache.Hit.MetadataOnly -> {
                        contentState.update { it.copy(isLoading = true, detail = hit.detail, loadError = null) }
                    }
                    null -> Unit
                }
            }
            val detail = withContext(dispatchers.io) { resolveAudioWorkDetail(cache, eligibility) }
            publishLoadedAudioDetail(detail)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: SiteException) {
            contentState.update {
                it.copy(isLoading = false, loadError = error.message.ifBlank { "加载失败" })
            }
        } catch (error: Throwable) {
            contentState.update {
                it.copy(isLoading = false, loadError = error.message ?: "加载失败")
            }
        }
    }
}

private suspend fun AudioWorkViewModel.publishLoadedAudioDetail(detail: VideoDetail) {
    val resolvedMediaId = detail.item.id.ifBlank { route.mediaId }
    val emptyStreamError = if (detail.streams.isEmpty()) "该作品暂无可播放的音频轨" else null
    // 音声详情默认保持待播/浏览态（绝不自动起播），仅预读历史听音进度供用户显式点击播放时续播。
    val saved = if (detail.streams.isNotEmpty()) {
        loadSavedAudioProgress(historyRepository, dispatchers, siteId, resolvedMediaId, route.mediaId)
    } else {
        null
    }
    contentState.update {
        it.copy(
            isLoading = false,
            detail = detail,
            loadError = emptyStreamError,
            savedResume = AudioWorkViewModel.resolveAudioResumeTarget(saved, it.editedStreams ?: detail.streams),
        )
    }
    cacheDetailTagsIfAllowed(resolvedMediaId, detail)
    historyRepository?.observeWatchProgress(siteId, resolvedMediaId)?.collect { progress ->
        contentState.update {
            it.copy(savedResume = AudioWorkViewModel.resolveAudioResumeTarget(progress, it.editedStreams ?: it.detail?.streams.orEmpty()))
        }
    }
}

private suspend fun AudioWorkViewModel.audioCacheAccess() = resolveDetailCacheAccess(
    siteId, route.mediaId, siteRegistry.get(siteId), siteRegistry.version(siteId),
    preferencesRepository?.currentSettings(), sessionStore, privateLibrary, dispatchers.io,
)

private suspend fun AudioWorkViewModel.resolveAudioWorkDetail(
    cache: WorkDetailCache? = null,
    eligibility: DetailCacheAccess? = null,
): VideoDetail {
    if (route.offlineOnly) {
        return libraryDownload.offlineWorkDetail(siteId, route) ?: error("该作品尚无完整离线下载")
    }
    val remote = try {
        loadAudioWorkDetail(siteRegistry, siteId, route)
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        val offline = libraryDownload.offlineWorkDetail(siteId, route)
        if (offline != null) {
            RavenLog.w("AudioWorkVM", "Using offline audio detail after remote failure", error)
            return offline
        }
        throw error
    }
    val current = if (eligibility != null) audioCacheAccess() else null
    if (cache != null && current != null && (current == eligibility || current.incognito)) {
        cache.write(
            siteId = siteId,
            url = route.url,
            authEpoch = current.authEpoch,
            pluginVersion = current.pluginVersion,
            detail = remote,
            incognito = current.incognito,
            allowDisk = current.allowDisk,
        )
    }
    return libraryDownload.offlineDetail(remote, siteId)
}

private suspend fun AudioWorkViewModel.isIncognitoNow(): Boolean {
    if (latestAppSettings.value.isIncognitoForSite(siteId)) return true
    val repo = preferencesRepository ?: return false
    return runCatchingCancellable { repo.currentSettings().isIncognitoForSite(siteId) }
        .onFailure {
            RavenLog.w("AudioWorkVM", "Failed to read incognito setting; failing closed (${it.javaClass.simpleName})", it)
        }
        .getOrDefault(true)
}

private fun AudioWorkViewModel.cacheDetailTagsIfAllowed(resolvedMediaId: String, detail: VideoDetail) {
    val repo = mediaTagCacheRepository ?: return
    if (siteId.isLocal || resolvedMediaId.isBlank()) return
    val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
    if (allTags.isEmpty()) return
    viewModelScope.launch(dispatchers.io) {
        if (!isIncognitoNow()) {
            runCatchingCancellable { repo.upsertTags(siteId, resolvedMediaId, allTags) }
                .onFailure {
                    RavenLog.w("AudioWorkVM", "Failed to cache audio detail tags (${it.javaClass.simpleName})", it)
                }
        }
    }
}

private suspend fun loadAudioWorkDetail(
    siteRegistry: SiteRegistry,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): VideoDetail {
    val plugin = siteRegistry.get(siteId)
        ?: throw SiteException.Unsupported("站点不可用：${route.siteId}")
    val source = plugin.videoSource
        ?: throw SiteException.Unsupported("站点不提供音声详情解析：${route.siteId}")
    val url = route.url.ifBlank {
        throw SiteException.Unsupported("缺少音声作品地址")
    }
    return source.loadVideoDetail(url)
}

private suspend fun loadSavedAudioProgress(
    historyRepository: HistoryRepository?,
    dispatchers: AppDispatchers,
    siteId: SiteId,
    resolvedMediaId: String,
    routeMediaId: String,
): WatchProgress? {
    val repo = historyRepository ?: return null
    return runCatching {
        withContext(dispatchers.io) {
            repo.getWatchProgress(siteId, resolvedMediaId)
                ?: if (resolvedMediaId != routeMediaId) repo.getWatchProgress(siteId, routeMediaId) else null
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
}

private fun resolveAudioMediaItem(
    detailItem: MediaItem?,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): MediaItem = detailItem ?: MediaItem(
    siteId = siteId,
    id = route.mediaId,
    url = route.url,
    kind = MediaKind.AUDIO,
    title = route.title.ifBlank { route.mediaId },
    coverUrl = route.coverUrl,
)

fun AudioWorkViewModel.toggleFavorite() {
    val repo = favoriteRepository ?: return
    val detail = contentState.value.detail
    val item = resolveAudioMediaItem(detail?.item, siteId, route)
    val tags = WorkTagSnapshot.distinctByIdentity(
        listOf(detail?.tags, detail?.characters, detail?.categories, detail?.item?.tags).filterNotNull().flatten(),
    )
    val extra = WorkTagSnapshot.merge(
        tags = tags,
        authors = WorkTagSnapshot.authorTags(detail?.authors.orEmpty(), item.author),
    )
    viewModelScope.launch {
        val added = repo.toggle(
            FavoriteItem(
                siteId = siteId,
                targetId = route.mediaId,
                kind = FavoriteKind.AUDIO,
                title = item.title,
                url = item.url.ifBlank { route.url },
                coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                addedAt = clockMs(),
                extra = extra,
            ),
        )
        _messages.tryEmit(if (added) "已收藏音声作品" else "已取消收藏")
    }
}

fun AudioWorkViewModel.setShelfMembership(shelfId: String, add: Boolean) {
    val repo = shelfRepository ?: return
    val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
    viewModelScope.launch(dispatchers.io) {
        if (add) {
            repo.addItem(
                shelfId = shelfId,
                item = ShelfItem(
                    shelfId = shelfId,
                    siteId = siteId,
                    mediaId = route.mediaId,
                    url = item.url.ifBlank { route.url },
                    kind = MediaKind.AUDIO,
                    title = item.title,
                    coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                    addedAt = clockMs(),
                ),
            )
        } else {
            repo.removeItem(shelfId, siteId, route.mediaId)
        }
    }
}

fun AudioWorkViewModel.createShelfAndAdd(name: String) {
    val repo = shelfRepository ?: return
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return
    val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
    viewModelScope.launch(dispatchers.io) {
        val created = repo.createShelf(name = trimmed)
        repo.addItem(
            shelfId = created.id,
            item = ShelfItem(
                shelfId = created.id,
                siteId = siteId,
                mediaId = route.mediaId,
                url = item.url.ifBlank { route.url },
                kind = MediaKind.AUDIO,
                title = item.title,
                coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                addedAt = clockMs(),
            ),
        )
        _messages.tryEmit("已加入片单「${created.name}」")
    }
}

internal fun AudioWorkViewModel.openLyrics() = contentState.update { it.copy(lyricsOpen = true) }
internal fun AudioWorkViewModel.closeLyrics() = contentState.update { it.copy(lyricsOpen = false) }

/** Reorders the active work's playback queue without dropping the current track or position. */
internal fun AudioWorkViewModel.movePlaybackTrack(from: Int, to: Int) {
    val state = uiState.value
    val streams = state.playbackStreams
    if (from !in streams.indices || to !in streams.indices || from == to) return
    val updated = streams.toMutableList().apply { add(to, removeAt(from)) }
    val current = state.playback?.currentTrackIndex ?: -1
    applyEditedTracks(updated, remapAudioIndexAfterMove(current, from, to), resetPosition = false)
}

/** Removes a track from the active work's playback queue; the current entry falls back to its neighbour. */
internal fun AudioWorkViewModel.removePlaybackTrack(index: Int) {
    val state = uiState.value
    val streams = state.playbackStreams
    if (index !in streams.indices) return
    if (streams.size <= 1) {
        _messages.tryEmit("至少保留一条音轨")
        return
    }
    val current = state.playback?.currentTrackIndex ?: -1
    val updated = streams.filterIndexed { position, _ -> position != index }
    val target = when {
        current < 0 -> 0
        index < current -> current - 1
        index == current -> current.coerceAtMost(updated.lastIndex)
        else -> current
    }
    applyEditedTracks(updated, target, resetPosition = index == current)
}

internal fun remapAudioIndexAfterMove(current: Int, from: Int, to: Int): Int = when {
    current < 0 -> current
    current == from -> to
    from < current && to >= current -> current - 1
    from > current && to <= current -> current + 1
    else -> current
}

/** Drag target estimate for the reorder list, shared with unit tests. */
internal fun resolveAudioReorderTarget(start: Int, offsetPx: Float, rowHeightPx: Int, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    val shift = (offsetPx / rowHeightPx.coerceAtLeast(1)).roundToInt()
    return (start + shift).coerceIn(0, itemCount - 1)
}

private fun AudioWorkViewModel.applyEditedTracks(
    streams: List<VideoStream>,
    currentIndex: Int,
    resetPosition: Boolean,
) {
    val labels = streams.map { it.label }
    contentState.update { state ->
        val previous = state.editedStreams ?: state.detail?.streams.orEmpty()
        val resume = state.savedResume?.let { saved ->
            val track = previous.getOrNull(saved.trackIndex)
            streams.indices.singleOrNull { streams[it] === track }?.let { saved.copy(trackIndex = it) }
        }
        state.copy(editedStreams = streams, editedTrackLabels = labels, savedResume = resume)
    }
    val state = uiState.value.let { it.copy(playbackStreams = streams) }
    val detail = state.detail ?: return
    if (!state.isLoadedWorkActive) return
    val target = currentIndex.coerceIn(0, streams.lastIndex)
    val position = if (resetPosition) 0L else state.playback?.positionMs ?: 0L
    val wasPlaying = state.playback?.isPlaying == true
    playbackPort.play(
        AudioWorkPlayback(
            siteId = detail.item.siteId,
            mediaId = detail.item.id,
            workUrl = detail.item.url.ifBlank { route.url },
            title = detail.item.title,
            coverUrl = detail.item.coverUrl,
            streams = streams,
            trackLabels = labels,
            startTrackIndex = target,
            startPositionMs = position.coerceAtLeast(0L),
            queueToken = queueStore?.sessionFor(route.queueToken, siteId, route.mediaId)?.token,
        ),
    )
    if (!wasPlaying) playbackPort.pause()
}

internal fun AudioWorkViewModel.moveQueueItem(from: Int, to: Int) {
    val store = queueStore ?: return
    val session = store.sessionFor(route.queueToken, siteId, route.mediaId) ?: return
    store.move(session.token, from, to)
}

internal fun AudioWorkViewModel.removeQueueItem(index: Int) {
    val store = queueStore ?: return
    val session = store.sessionFor(route.queueToken, siteId, route.mediaId) ?: return
    if (index == session.currentIndex) {
        _messages.tryEmit("当前播放项不可移除")
        return
    }
    store.removeAt(session.token, index)
}

/** Adds the current audio work to the shared offline download system (one unit per track). */
internal class AudioWorkLibraryDownload(
    private val coordinatorProvider: (() -> DownloadCoordinator)?,
    private val downloads: AudioWorkDownloads,
    private val detail: () -> VideoDetail?,
    private val scope: CoroutineScope,
    private val message: suspend (String) -> Unit,
) {
    val available: Boolean get() = coordinatorProvider != null

    /** Swaps online track URLs for completed offline files when this work was downloaded. */
    suspend fun offlineDetail(detail: VideoDetail, siteId: SiteId): VideoDetail {
        val local = offlineStreams(siteId, detail.item.id)
        return if (local.isEmpty()) detail else detail.copy(streams = local)
    }

    suspend fun offlineStreams(siteId: SiteId, mediaId: String): List<VideoStream> {
        val handle = coordinatorProvider?.invoke()?.findOfflineHandle(siteId, mediaId, MediaKind.AUDIO)
            as? OfflineMediaHandle.OfflineAudio ?: return emptyList()
        return offlineAudioStreams(handle)
    }

    /** Builds the work detail from persisted download metadata when no site request is possible. */
    suspend fun offlineWorkDetail(siteId: SiteId, route: RavenRoute.AudioWork): VideoDetail? {
        val coordinator = coordinatorProvider?.invoke() ?: return null
        val handle = coordinator.findOfflineHandle(siteId, route.mediaId, MediaKind.AUDIO)
            as? OfflineMediaHandle.OfflineAudio ?: return null
        if (handle.files.isEmpty()) return null
        return buildOfflineAudioDetail(route, siteId, handle)
    }

    fun enqueue() {
        val coordinator = coordinatorProvider?.invoke() ?: return
        val spec = downloads.librarySpec(detail()) ?: run {
            scope.launch { message("暂无可下载的音轨") }
            return
        }
        scope.launch {
            runCatching { coordinator.enqueueFile(spec) }
                .onSuccess { message("已加入下载：${spec.title}") }
                .onFailure { message(it.message?.takeIf(String::isNotBlank) ?: "加入下载失败") }
        }
    }
}
