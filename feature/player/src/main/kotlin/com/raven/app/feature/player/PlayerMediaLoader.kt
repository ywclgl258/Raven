package com.raven.app.feature.player

import android.graphics.Bitmap
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.LocalSeekPreviewDecoder
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Media resolution extracted from [PlayerViewModel]: online detail parsing, local/offline
 * fallback, one-shot expired-stream refresh, best-effort offline metadata enrichment, seek
 * preview decoding, and the engine observation that drives refresh/auto-fullscreen.
 */
internal class PlayerMediaLoader(
    private val session: PlayerSessionState,
    private val siteRegistry: SiteRegistry,
    private val playback: PlayerPlaybackPort,
    private val offline: PlayerOfflinePort,
    private val preferencesRepository: PreferencesRepository,
    private val progress: PlayerProgressPolicy,
    private val library: PlayerLibraryCoordinator,
) {
    private val _seekPreviewFrame = MutableStateFlow<Bitmap?>(null)
    val seekPreviewFrame: StateFlow<Bitmap?> = _seekPreviewFrame.asStateFlow()

    private var metadataEnrichJob: Job? = null
    private var refreshStreamJob: Job? = null
    private var seekPreviewJob: Job? = null
    private var seekPreviewDecoder: LocalSeekPreviewDecoder? = null
    private var lastHandledEndedKey: String? = null

    fun normalizeArgs(args: PlayerLaunchArgs): PlayerLaunchArgs {
        val parsedLocalId = LocalLibraryImporter.parseLocalBookId(args.url)
        return if (parsedLocalId != null) {
            args.copy(siteId = SiteId.LOCAL, mediaId = parsedLocalId)
        } else {
            args
        }
    }

    fun siteDisplayName(siteId: SiteId): String = when {
        siteId.isLocal -> "本地内容"
        else -> siteRegistry.get(siteId)?.descriptor?.displayName ?: siteId.value
    }

    /** Cancels work that is only valid for the previous media target. */
    fun cancelPendingWork() {
        metadataEnrichJob?.cancel()
        refreshStreamJob?.cancel()
        lastHandledEndedKey = null
    }

    /**
     * Resolves the target in place: progress resume -> local import -> offline cache -> online
     * detail + stream playback. Progress is persisted by [progress] on the caller side.
     */
    suspend fun load(args: PlayerLaunchArgs) {
        val savedProgress = progress.progressFor(args.siteId, args.mediaId)
        val resumePositionMs = progress.resumePositionOf(savedProgress)

        val appSettings = runCatchingCancellable { preferencesRepository.currentSettings() }
            .getOrDefault(AppSettings())
        session.latestAppSettings.value = appSettings
        val effectiveArgs = args.copy(autoplay = args.autoplay && appSettings.autoplayVideo)
        val effectivePrefs = runCatchingCancellable {
            preferencesRepository.observeEffectivePlaybackPreferences(args.siteId).first()
        }.getOrDefault(
            PlaybackPreferences(
                siteId = args.siteId,
                defaultSpeed = appSettings.defaultPlaybackSpeed,
                preferredQuality = appSettings.preferredQuality,
                autoFullscreen = appSettings.autoFullscreen,
            ),
        )
        session.effectivePlaybackPrefs.value = effectivePrefs

        val initialSpeed = (session.localState.value.sessionUserSpeed ?: effectivePrefs.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        playback.setPlaybackSpeed(initialSpeed)

        // Branch 1: Locally imported video (`SiteId.LOCAL` or `ravenlocal://` / `r34local://`)
        val parsedLocalId = LocalLibraryImporter.parseLocalBookId(args.url)
        if (args.siteId.isLocal || parsedLocalId != null) {
            val bookId = parsedLocalId ?: args.mediaId
            loadLocalVideo(effectiveArgs, bookId, resumePositionMs)
            return
        }

        // Branch 2: Check offline downloaded video handle first
        val offlineHandle = runCatchingCancellable {
            offline.findOfflineHandle(args.siteId, args.mediaId, MediaKind.VIDEO)
        }.getOrNull()

        when (offlineHandle) {
            is OfflineMediaHandle.LocalVideo -> {
                loadLocalVideo(effectiveArgs, offlineHandle.bookId, resumePositionMs, explicitPath = offlineHandle.filePath)
                return
            }
            is OfflineMediaHandle.OfflineVideo -> {
                loadOfflineVideo(effectiveArgs, offlineHandle, resumePositionMs)
                return
            }
            else -> {
                if (args.offlineOnly) {
                    session.localState.update {
                        it.copy(
                            isLoadingDetail = false,
                            loadError = "该视频尚未完成离线下载，无法在纯离线模式下播放",
                        )
                    }
                    return
                }
            }
        }

        // Branch 3: Online video detail + stream playback
        val plugin = siteRegistry.get(args.siteId)
        val videoSource = plugin?.videoSource
        if (videoSource == null) {
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    loadError = "当前站点暂不支持视频播放",
                )
            }
            return
        }

        val detail = try {
            withContext(session.dispatchers.io) {
                videoSource.loadVideoDetail(args.url)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (auth: SiteException.AuthRequired) {
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    requiresAuth = true,
                    loadError = auth.message.ifBlank { "该视频需要登录后观看" },
                )
            }
            return
        } catch (error: Throwable) {
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    loadError = error.message?.takeIf { it.isNotBlank() } ?: "加载视频详情失败",
                )
            }
            return
        }

        currentCoroutineContext().ensureActive()
        val resolvedMediaId = detail.item.id.ifBlank { args.mediaId }
        val resolvedUrl = detail.item.url.ifBlank { args.url }
        var effectiveResumeMs = resumePositionMs
        if (resolvedMediaId != args.mediaId && savedProgress == null) {
            val resolvedProgress = progress.progressFor(args.siteId, resolvedMediaId)
            effectiveResumeMs = progress.resumePositionOf(resolvedProgress)
        }
        val normalizedTarget = if (resolvedMediaId != args.mediaId || resolvedUrl != args.url) {
            effectiveArgs.copy(mediaId = resolvedMediaId, url = resolvedUrl)
        } else {
            effectiveArgs
        }
        if (normalizedTarget != session.activeTarget.value) {
            session.activeTarget.value = normalizedTarget
            session.sideEffects.tryEmit(PlayerSideEffect.ActiveMediaChanged(normalizedTarget))
        }

        library.cacheDetailTags(args.siteId, resolvedMediaId, detail)
        val resumeNotice = if (effectiveResumeMs > 0L) {
            "已从 ${RavenFormatters.formatDurationMs(effectiveResumeMs)} 续播"
        } else {
            null
        }

        session.localState.update {
            it.copy(
                isLoadingDetail = false,
                detail = detail,
                loadError = null,
                requiresAuth = false,
                resumedFromMs = effectiveResumeMs.takeIf { pos -> pos > 0L },
                localNotice = resumeNotice,
            )
        }

        if (detail.streams.isEmpty()) {
            if (detail.externalPlayers.isEmpty()) {
                session.localState.update { it.copy(loadError = "未找到可播放的视频流") }
            } else {
                session.postNotice("当前视频仅支持站外播放器打开")
            }
            return
        }

        val preferredQuality = effectivePrefs.preferredQuality.ifBlank { appSettings.preferredQuality }
        try {
            currentCoroutineContext().ensureActive()
            playback.loadOnline(
                siteId = normalizedTarget.siteId,
                mediaId = resolvedMediaId,
                sourceUrl = resolvedUrl,
                streams = detail.streams,
                preferredQuality = preferredQuality,
                startPositionMs = effectiveResumeMs,
                autoPlay = normalizedTarget.autoplay,
                streamCacheEnabled = appSettings.streamCacheEnabled,
                seekCacheEnabled = appSettings.seekCacheEnabled,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            session.localState.update {
                it.copy(loadError = error.message?.takeIf { it.isNotBlank() } ?: "视频初始化失败")
            }
        }
    }

    /**
     * Observes engine state while playback is live:
     * - refreshes an expired stream URL once on online (non-decoder) errors,
     * - persists completion exactly once and asks the queue to start auto-continue,
     * - requests one-shot auto-fullscreen for manual playback only.
     */
    fun startEngineObservation(onEnded: () -> Unit) {
        session.scope.launch {
            playback.state.collect { engine ->
                val target = session.activeTarget.value ?: return@collect

                val isDecoderError = engine.errorCode?.let(PlayerSessionController::isDecoderErrorCode) == true
                if (engine.errorMessage != null &&
                    !isDecoderError &&
                    !engine.isOffline &&
                    !engine.isLocal &&
                    !engine.hasRefreshedExpiredStream &&
                    !session.localState.value.isRefreshingExpiredStream
                ) {
                    triggerExpiredStreamRefresh(target)
                }

                if (engine.isEnded &&
                    engine.siteId == target.siteId &&
                    engine.mediaId == target.mediaId &&
                    lastHandledEndedKey != target.compositeKey
                ) {
                    lastHandledEndedKey = target.compositeKey
                    runCatchingCancellable { progress.persist(target, force = true) }
                    onEnded()
                }

                val local = session.localState.value
                // `target.autoplay` is already normalized by the loader (autoplay preference applied
                // at load time); recomputing it would let a later preference change retrigger
                // fullscreen for an already auto-started target.
                if (!target.autoplay &&
                    engine.isInitialized &&
                    engine.isPlaying &&
                    engine.videoWidth > 0 &&
                    engine.videoHeight > 0 &&
                    engine.siteId == target.siteId &&
                    engine.mediaId == target.mediaId &&
                    !local.isFullscreen &&
                    local.autoFullscreenTriggeredForKey != target.compositeKey
                ) {
                    if (session.effectivePlaybackPrefs.value.autoFullscreen) {
                        session.localState.update { it.copy(autoFullscreenTriggeredForKey = target.compositeKey) }
                        session.sideEffects.tryEmit(
                            PlayerSideEffect.RequestAutoFullscreen(
                                landscape = engine.videoWidth >= engine.videoHeight,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun requestSeekPreviewFrame(positionMs: Long) {
        val decoder = seekPreviewDecoder ?: return
        val durationMs = progress.currentEffectiveDurationMs()
        seekPreviewJob?.cancel()
        seekPreviewJob = session.scope.launch {
            val bitmap = runCatching {
                decoder.frameAt(
                    positionMs = positionMs,
                    durationMs = if (durationMs > 0L) durationMs else Long.MAX_VALUE,
                )
            }.getOrNull()
            _seekPreviewFrame.value = bitmap
        }
    }

    fun clearSeekPreviewFrame() {
        seekPreviewJob?.cancel()
        seekPreviewJob = null
        _seekPreviewFrame.value = null
    }

    suspend fun closeSeekPreview() {
        clearSeekPreviewFrame()
        val existing = seekPreviewDecoder
        seekPreviewDecoder = null
        session.localState.update { it.copy(hasSeekPreview = false) }
        if (existing != null) {
            withContext(NonCancellable) {
                runCatching { existing.close() }
            }
        }
    }

    /** Releases decoder/trackers when the ViewModel is cleared; persistence outlives the VM. */
    fun dispose() {
        metadataEnrichJob?.cancel()
        refreshStreamJob?.cancel()
        seekPreviewJob?.cancel()
        val decoder = seekPreviewDecoder
        seekPreviewDecoder = null
        if (decoder != null) {
            session.backgroundScope.launch {
                withContext(NonCancellable) {
                    runCatching { decoder.close() }
                }
            }
        }
    }

    private suspend fun loadLocalVideo(
        args: PlayerLaunchArgs,
        bookId: String,
        resumePositionMs: Long,
        explicitPath: String? = null,
    ) {
        val filePath = explicitPath ?: offline.getLocalVideoFile(bookId)?.absolutePath
        if (filePath.isNullOrBlank()) {
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    loadError = "本地视频文件不存在或已被移除",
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
            attachSeekPreviewDecoder()
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    detail = syntheticDetail,
                    loadError = null,
                    resumedFromMs = resumePositionMs.takeIf { pos -> pos > 0L },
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
                    isLoadingDetail = false,
                    loadError = error.message?.takeIf { it.isNotBlank() } ?: "无法打开本地视频文件",
                )
            }
        }
    }

    private suspend fun loadOfflineVideo(
        args: PlayerLaunchArgs,
        handle: OfflineMediaHandle.OfflineVideo,
        resumePositionMs: Long,
    ) {
        val placeholderItem = MediaItem(
            siteId = args.siteId,
            id = args.mediaId,
            url = args.url,
            kind = MediaKind.VIDEO,
            title = args.title.ifBlank { args.mediaId },
            coverUrl = args.coverUrl,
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
            attachSeekPreviewDecoder()
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    detail = VideoDetail(item = placeholderItem),
                    loadError = null,
                    resumedFromMs = resumePositionMs.takeIf { pos -> pos > 0L },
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
                    isLoadingDetail = false,
                    loadError = error.message?.takeIf { it.isNotBlank() } ?: "离线视频加载失败",
                )
            }
            return
        }

        // Best-effort metadata enrichment when online mode is allowed (never interrupts offline playback)
        if (!args.offlineOnly) {
            val videoSource = siteRegistry.get(args.siteId)?.videoSource ?: return
            metadataEnrichJob = session.scope.launch {
                val enriched = runCatchingCancellable {
                    withContext(session.dispatchers.io) { videoSource.loadVideoDetail(args.url) }
                }.getOrNull() ?: return@launch
                if (session.activeTarget.value?.compositeKey == args.compositeKey) {
                    session.localState.update { it.copy(detail = enriched) }
                    library.cacheDetailTags(args.siteId, enriched.item.id.ifBlank { args.mediaId }, enriched)
                }
            }
        }
    }

    private fun triggerExpiredStreamRefresh(target: PlayerLaunchArgs) {
        val videoSource = siteRegistry.get(target.siteId)?.videoSource ?: return
        session.localState.update { it.copy(isRefreshingExpiredStream = true) }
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
                            detail = current.detail?.copy(streams = refreshedStreams),
                            localNotice = "播放地址已自动刷新",
                        )
                    }
                }
            } finally {
                session.localState.update { it.copy(isRefreshingExpiredStream = false) }
            }
        }
    }

    private fun attachSeekPreviewDecoder() {
        val decoder = runCatching { playback.openSeekPreview() }.getOrNull()
        seekPreviewDecoder = decoder
        session.localState.update { it.copy(hasSeekPreview = decoder != null) }
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
}

/**
 * Related-video filtering + preference ranking (blocked terms, cached tags, and liked-tag
 * weights). Lives with the media loader per roadmap §4.1.
 */
internal fun rankPlayerRelatedVideos(
    detail: VideoDetail?,
    title: String,
    authors: List<AuthorRef>,
    blockedTerms: Set<String>,
    tagDictionary: TagDictionary,
    cachedTagsByKey: Map<String, List<TagRef>>,
    likedTagWeights: List<LikedTagWeight>,
): List<MediaItem> {
    val allowed = detail?.related.orEmpty().filter { related ->
        ContentFilter.isAllowed(
            item = related,
            blockedTerms = blockedTerms,
            tagDictionary = tagDictionary,
            extraTags = cachedTagsByKey[related.compositeKey].orEmpty(),
        )
    }
    return if (detail != null && allowed.size > 1) {
        LikeRecommendationEngine.rankSimilarWorks(
            sourceTitle = title,
            sourceAuthors = authors.map { it.name },
            sourceTags = detail.tags + detail.characters + detail.categories + detail.item.tags,
            sourceCompositeKey = detail.item.compositeKey,
            sourceMediaId = detail.item.id,
            candidates = allowed,
            likedTagWeights = likedTagWeights,
            cachedTagsByKey = cachedTagsByKey,
            limit = 20,
        )
    } else {
        allowed
    }
}
