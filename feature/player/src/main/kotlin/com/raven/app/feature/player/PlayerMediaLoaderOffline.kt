package com.raven.app.feature.player

import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal suspend fun PlayerMediaLoader.loadLocalVideo(
    args: PlayerLaunchArgs,
    bookId: String,
    resumePositionMs: Long,
    explicitPath: String? = null,
) {
    val filePath = explicitPath ?: offline.getLocalVideoFile(bookId)?.absolutePath
    if (filePath.isNullOrBlank()) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    isLocalVideoMissing = true,
                ),
            )
        }
        return
    }

    val localBook = offline.getLocalBook(bookId)
    val item = localBook?.let(offline::localBookToMediaItem) ?: MediaItem(
        siteId = SiteId.LOCAL,
        id = bookId,
        url = args.url.ifBlank { LocalLibraryImporter.buildLocalUri(bookId) },
        kind = MediaKind.VIDEO,
        title = args.title.ifBlank { "本地视频" },
        coverUrl = args.coverUrl,
    )
    val syntheticDetail = VideoDetail(item = item)

    try {
        playback.loadLocalFile(
            siteId = SiteId.LOCAL,
            mediaId = bookId,
            filePath = filePath,
            startPositionMs = resumePositionMs,
            autoPlay = args.autoplay,
        )
        attachSeekPreview(SiteId.LOCAL)
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    detail = syntheticDetail,
                    loadError = null,
                    resumedFromMs = resumePositionMs.takeIf { pos -> pos > 0L },
                ),
                localNotice = if (resumePositionMs > 0L) {
                    "已从 ${RavenFormatters.formatDurationMs(resumePositionMs)} 续播"
                } else {
                    null
                },
            )
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Throwable) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    loadError = error.message?.takeIf { it.isNotBlank() } ?: "无法打开本地视频文件",
                ),
            )
        }
    }
}

internal suspend fun PlayerMediaLoader.loadOfflineVideo(
    args: PlayerLaunchArgs,
    handle: OfflineMediaHandle.OfflineVideo,
    resumePositionMs: Long,
) {
    val placeholderItem = MediaItem(
        siteId = args.siteId,
        id = args.mediaId,
        url = args.url.ifBlank { handle.url },
        kind = MediaKind.VIDEO,
        title = args.title.ifBlank { handle.title }.ifBlank { args.mediaId },
        coverUrl = args.coverUrl.ifBlank { handle.coverUrl },
        author = handle.authors.firstOrNull(),
        tags = handle.tags,
    )
    val offlineDetail = VideoDetail(
        item = placeholderItem,
        description = handle.description,
        tags = handle.tags,
        authors = handle.authors,
    )
    try {
        playback.loadOffline(
            siteId = args.siteId,
            mediaId = args.mediaId,
            sourceUrl = args.url,
            cacheKey = handle.cacheKey,
            sourceRoot = handle.sourceRoot,
            qualityLabel = handle.quality,
            startPositionMs = resumePositionMs,
            autoPlay = args.autoplay,
        )
        attachSeekPreview(args.siteId)
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    detail = offlineDetail,
                    loadError = null,
                    resumedFromMs = resumePositionMs.takeIf { pos -> pos > 0L },
                ),
                localNotice = if (resumePositionMs > 0L) {
                    "离线播放 · 已从 ${RavenFormatters.formatDurationMs(resumePositionMs)} 续播"
                } else {
                    "正在使用离线缓存播放"
                },
            )
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Throwable) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    loadError = error.message?.takeIf { it.isNotBlank() } ?: "离线视频加载失败",
                ),
            )
        }
        return
    }

    // Best-effort metadata enrichment when online mode is allowed (never interrupts offline playback)
    if (!args.offlineOnly) {
        val videoSource = siteRegistry.record(args.siteId)?.videoSource ?: return
        metadataEnrichJob = session.scope.launch {
            val enriched = runCatchingCancellable {
                withContext(session.dispatchers.io) { videoSource.loadVideoDetail(args.url) }
            }.getOrNull() ?: return@launch
            if (session.activeTarget.value?.compositeKey == args.compositeKey) {
                session.localState.update {
                    it.copy(
                        ui = it.ui.copy(
                            detail = enriched,
                            hasSeekPreview = seekPreviewController != null &&
                                (it.ui.hasSeekPreview || !enriched.seekPreviewVttUrl.isNullOrBlank()),
                        ),
                    )
                }
                library.cacheDetailTags(args.siteId, enriched.item.id.ifBlank { args.mediaId }, enriched)
            }
        }
    }
}

internal fun PlayerMediaLoader.triggerExpiredStreamRefresh(target: PlayerLaunchArgs) {
    val videoSource = siteRegistry.record(target.siteId)?.videoSource ?: return
    session.localState.update { it.copy(ui = it.ui.copy(isRefreshingExpiredStream = true)) }
    refreshStreamJob?.cancel()
    refreshStreamJob = session.scope.launch {
        try {
            var refreshedStreams: List<VideoStream> = emptyList()
            val refreshed = playback.refreshExpiredStream {
                withContext(session.dispatchers.io) {
                    videoSource.refreshStreams(target.url).also { refreshedStreams = it }
                }
            }
            if (refreshed && refreshedStreams.isNotEmpty() &&
                session.activeTarget.value?.compositeKey == target.compositeKey
            ) {
                session.localState.update { current ->
                    current.copy(
                        ui = current.ui.copy(
                            detail = current.ui.detail?.copy(streams = refreshedStreams),
                        ),
                        localNotice = "播放地址已自动刷新",
                    )
                }
                detailCache?.updateRefreshedStreams(
                    siteId = target.siteId,
                    url = target.url,
                    authEpoch = session.siteSessions?.authEpoch(target.siteId) ?: 0L,
                    pluginVersion = siteRegistry.version(target.siteId),
                    streams = refreshedStreams,
                )
            }
        } finally {
            session.localState.update { it.copy(ui = it.ui.copy(isRefreshingExpiredStream = false)) }
        }
    }
}
