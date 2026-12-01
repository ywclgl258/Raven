package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.media3.common.Player
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.SeekPreviewController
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
import com.raven.app.core.sitespi.VideoSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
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
    private var seekPreviewRequests: Channel<Long>? = null
    private var seekPreviewController: SeekPreviewController? = null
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
        clearSeekPreviewFrame()
        lastHandledEndedKey = null
    }

    /**
     * Resolves the target in place: progress resume -> local import -> offline cache -> online
     * detail + stream playback. Progress is persisted by [progress] on the caller side.
     */
    suspend fun load(args: PlayerLaunchArgs) {
        val explicitPosition = args.startPositionMs?.takeIf { it >= 0 }
        val savedProgress = if (explicitPosition == null) progress.progressFor(args.siteId, args.mediaId) else null
        val resumePositionMs = explicitPosition ?: progress.resumePositionOf(savedProgress)

        val launch = prepareLaunchSettings(args)
        val effectiveArgs = launch.args
        val appSettings = launch.settings
        val effectivePrefs = launch.preferences
        session.latestAppSettings.value = appSettings
        session.effectivePlaybackPrefs.value = effectivePrefs
        // P1-V1: Always synchronize normalized autoplay back to activeTarget before branching
        // so local/offline playback honors manual-play auto-fullscreen consistently with online.
        if (effectiveArgs != session.activeTarget.value) {
            session.activeTarget.value = effectiveArgs
        }
        playback.setPlaybackSpeed(launch.speed)
        playback.setVolumeBoostPercent(appSettings.volumeBoostPercent)

        // Branches 1 + 2: locally imported video, then offline downloaded video handle.
        if (tryLoadLocalOrOffline(args, effectiveArgs, resumePositionMs)) return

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

        val detail = fetchOnlineDetail(videoSource, args.url) ?: return

        currentCoroutineContext().ensureActive()
        val resolvedMediaId = detail.item.id.ifBlank { args.mediaId }
        val resolvedUrl = detail.item.url.ifBlank { args.url }
        var effectiveResumeMs = resumePositionMs
        if (explicitPosition == null && resolvedMediaId != args.mediaId && savedProgress == null) {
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

        startOnlinePlayback(
            sourceSiteId = args.siteId,
            target = normalizedTarget,
            detail = detail,
            preferredQuality = effectivePrefs.preferredQuality.ifBlank { appSettings.preferredQuality },
            startPositionMs = effectiveResumeMs,
            settings = appSettings,
        )
    }

    /**
     * Branch 1: locally imported video (`SiteId.LOCAL` or `ravenlocal://` / `r34local://`);
     * Branch 2: offline downloaded video handle. Returns `true` when the load was fully handled
     * here (including the offline-only "not downloaded" error) and online resolution must stop.
     */
    private suspend fun tryLoadLocalOrOffline(
        args: PlayerLaunchArgs,
        effectiveArgs: PlayerLaunchArgs,
        resumePositionMs: Long,
    ): Boolean {
        val parsedLocalId = LocalLibraryImporter.parseLocalBookId(args.url)
        if (args.siteId.isLocal || parsedLocalId != null) {
            val bookId = parsedLocalId ?: args.mediaId
            loadLocalVideo(effectiveArgs, bookId, resumePositionMs)
            return true
        }

        val offlineHandle = runCatchingCancellable {
            offline.findOfflineHandle(args.siteId, args.mediaId, MediaKind.VIDEO)
        }.getOrNull()

        when (offlineHandle) {
            is OfflineMediaHandle.LocalVideo -> {
                loadLocalVideo(effectiveArgs, offlineHandle.bookId, resumePositionMs, explicitPath = offlineHandle.filePath)
                return true
            }
            is OfflineMediaHandle.OfflineVideo -> {
                loadOfflineVideo(effectiveArgs, offlineHandle, resumePositionMs)
                return true
            }
            else -> {
                if (args.offlineOnly) {
                    session.localState.update {
                        it.copy(
                            isLoadingDetail = false,
                            loadError = "该视频尚未完成离线下载，无法在纯离线模式下播放",
                        )
                    }
                    return true
                }
            }
        }
        return false
    }

    /** Loads the online detail; on failure publishes the mapped error state and returns `null`. */
    private suspend fun fetchOnlineDetail(videoSource: VideoSource, url: String): VideoDetail? =
        try {
            withContext(session.dispatchers.io) {
                videoSource.loadVideoDetail(url)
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
            null
        } catch (limited: SiteException.RateLimited) {
            val retry = limited.retryAfterSeconds
            val msg = if (retry != null && retry > 0L) {
                "当前路线已触发站点限流，建议切换代理路线/节点，或 ${retry} 秒后重试"
            } else {
                limited.message.takeIf { it.contains("路线") || it.contains("节点") }
                    ?: "当前路线已触发站点限流，建议切换代理路线/节点或稍后重试"
            }
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    requiresAuth = false,
                    loadError = msg,
                )
            }
            null
        } catch (error: Throwable) {
            session.localState.update {
                it.copy(
                    isLoadingDetail = false,
                    requiresAuth = false,
                    loadError = error.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载视频详情失败",
                )
            }
            null
        }

    private suspend fun startOnlinePlayback(
        sourceSiteId: SiteId,
        target: PlayerLaunchArgs,
        detail: VideoDetail,
        preferredQuality: String,
        startPositionMs: Long,
        settings: AppSettings,
    ) {
        try {
            currentCoroutineContext().ensureActive()
            playback.loadOnline(
                siteId = target.siteId,
                mediaId = target.mediaId,
                sourceUrl = target.url,
                streams = detail.streams,
                preferredQuality = preferredQuality,
                startPositionMs = startPositionMs,
                autoPlay = target.autoplay,
                streamCacheEnabled = settings.streamCacheEnabled,
                seekCacheEnabled = settings.seekCacheEnabled,
            )
            val vttUrl = detail.seekPreviewVttUrl
            if (!vttUrl.isNullOrBlank()) attachSeekPreview(sourceSiteId, vttUrl)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            session.localState.update {
                it.copy(loadError = error.message?.takeIf { it.isNotBlank() } ?: "视频初始化失败")
            }
        }
    }

    private data class PreparedLaunch(
        val args: PlayerLaunchArgs,
        val settings: AppSettings,
        val preferences: PlaybackPreferences,
        val speed: Float,
    )

    private suspend fun prepareLaunchSettings(args: PlayerLaunchArgs): PreparedLaunch {
        val appSettings = runCatchingCancellable { preferencesRepository.currentSettings() }
            .getOrDefault(AppSettings())
        val prefs = runCatchingCancellable {
            preferencesRepository.observeEffectivePlaybackPreferences(args.siteId).first()
        }.getOrDefault(
            PlaybackPreferences(
                siteId = args.siteId,
                defaultSpeed = appSettings.defaultPlaybackSpeed,
                preferredQuality = appSettings.preferredQuality,
                autoFullscreen = appSettings.autoFullscreen,
            ),
        )
        val speed = (session.localState.value.sessionUserSpeed ?: prefs.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        return PreparedLaunch(
            args = args.copy(autoplay = args.autoplay && appSettings.autoplayVideo),
            settings = appSettings,
            preferences = prefs,
            speed = speed,
        )
    }

    /**
     * Observes engine state while playback is live:
     * - refreshes an expired stream URL once on online (non-decoder) errors,
     * - persists completion exactly once and asks the queue to start auto-continue,
     * - requests one-shot auto-fullscreen for manual playback only.
     */
    fun startEngineObservation(onEnded: () -> Unit) {
        session.scope.launch {
            var observedTargetKey: String? = null
            var wasPlaying = false
            var pendingManualPlayKey: String? = null

            playback.state.collect { engine ->
                val target = session.activeTarget.value ?: return@collect
                val matchesTarget = engine.isInitialized &&
                    engine.siteId == target.siteId &&
                    engine.mediaId == target.mediaId

                if (observedTargetKey != target.compositeKey) {
                    observedTargetKey = target.compositeKey
                    wasPlaying = false
                    pendingManualPlayKey = null
                }

                if (matchesTarget &&
                    (engine.playbackState == Player.STATE_READY || engine.isVideoFrameReady || engine.isPlaying)
                ) {
                    progress.markPlaybackReady(target.compositeKey)
                }

                val isDecoderError = engine.errorCode?.let(PlayerSessionController::isDecoderErrorCode) == true
                if (matchesTarget &&
                    engine.errorMessage != null &&
                    !isDecoderError &&
                    !engine.isOffline &&
                    !engine.isLocal &&
                    !engine.hasRefreshedExpiredStream &&
                    !session.localState.value.isRefreshingExpiredStream
                ) {
                    triggerExpiredStreamRefresh(target)
                }

                if (matchesTarget &&
                    engine.isEnded &&
                    lastHandledEndedKey != target.compositeKey
                ) {
                    lastHandledEndedKey = target.compositeKey
                    runCatchingCancellable { progress.persist(target, force = true) }
                    onEnded()
                }

                val local = session.localState.value
                val nowPlaying = matchesTarget && engine.isPlaying
                val startedManualPlayEdge = !wasPlaying && nowPlaying && !target.autoplay
                if (matchesTarget) {
                    wasPlaying = nowPlaying
                }
                if (!nowPlaying || session.activeSheetOpen.value || target.autoplay) {
                    if (pendingManualPlayKey == target.compositeKey) {
                        pendingManualPlayKey = null
                    }
                } else if (startedManualPlayEdge &&
                    !local.isFullscreen &&
                    local.autoFullscreenTriggeredForKey != target.compositeKey &&
                    session.effectivePlaybackPrefs.value.autoFullscreen
                ) {
                    pendingManualPlayKey = target.compositeKey
                }

                // `target.autoplay` is already normalized by the loader (autoplay preference applied
                // at load time); auto-fullscreen only triggers on a manual play edge while no
                // modal sheet is open (never when auto-playing, and never inside Settings sheet).
                if (pendingManualPlayKey == target.compositeKey &&
                    !target.autoplay &&
                    matchesTarget &&
                    engine.isPlaying &&
                    engine.videoWidth > 0 &&
                    engine.videoHeight > 0 &&
                    !local.isFullscreen &&
                    !session.activeSheetOpen.value &&
                    local.autoFullscreenTriggeredForKey != target.compositeKey &&
                    session.effectivePlaybackPrefs.value.autoFullscreen
                ) {
                    pendingManualPlayKey = null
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

    fun requestSeekPreviewFrame(positionMs: Long) {
        val controller = seekPreviewController ?: return
        if (!session.localState.value.hasSeekPreview) return
        val requests = seekPreviewRequests ?: Channel<Long>(Channel.CONFLATED).also { channel ->
            seekPreviewRequests = channel
            seekPreviewJob = session.scope.launch {
                for (position in channel) {
                    val frame = runCatchingCancellable {
                        controller.frameAt(
                            positionMs = position,
                            durationMs = progress.currentEffectiveDurationMs(),
                            vttUrl = session.localState.value.detail?.seekPreviewVttUrl,
                        )
                    }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    _seekPreviewFrame.value = frame
                }
            }
        }
        requests.trySend(positionMs)
    }

    fun clearSeekPreviewFrame() {
        seekPreviewJob?.cancel()
        seekPreviewJob = null
        seekPreviewRequests?.cancel()
        seekPreviewRequests = null
        _seekPreviewFrame.value = null
    }

    suspend fun closeSeekPreview() {
        clearSeekPreviewFrame()
        val existing = seekPreviewController
        seekPreviewController = null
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
        clearSeekPreviewFrame()
        val controller = seekPreviewController
        seekPreviewController = null
        if (controller != null) {
            session.backgroundScope.launch {
                withContext(NonCancellable) {
                    runCatching { controller.close() }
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
            attachSeekPreview(SiteId.LOCAL)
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
            attachSeekPreview(args.siteId)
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
                    session.localState.update {
                        it.copy(
                            detail = enriched,
                            hasSeekPreview = seekPreviewController != null &&
                                (it.hasSeekPreview || !enriched.seekPreviewVttUrl.isNullOrBlank()),
                        )
                    }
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

    private fun attachSeekPreview(siteId: SiteId, vttUrl: String? = null) {
        val controller = runCatching { playback.openSeekPreview(siteId) }.getOrNull()
        seekPreviewController = controller
        session.localState.update {
            it.copy(hasSeekPreview = controller != null && (controller.hasLocalDecoder || !vttUrl.isNullOrBlank()))
        }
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
