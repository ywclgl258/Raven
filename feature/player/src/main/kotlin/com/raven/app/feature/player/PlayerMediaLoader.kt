package com.raven.app.feature.player

import android.graphics.Bitmap
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.SeekPreviewController
import com.raven.app.core.media.storage.DetailCacheAccess
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.resolveDetailCacheAccess
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.playbackSources
import com.raven.app.core.sitespi.withPlaybackSources
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Media resolution extracted from [PlayerViewModel]: online detail parsing, local/offline
 * fallback, one-shot expired-stream refresh, best-effort offline metadata enrichment, seek
 * preview decoding, and the engine observation that drives refresh/auto-fullscreen.
 */
internal class PlayerMediaLoader(
    internal val session: PlayerSessionState,
    internal val siteRegistry: SiteRegistry,
    internal val playback: PlayerPlaybackPort,
    internal val offline: PlayerOfflinePort,
    internal val preferencesRepository: PreferencesRepository,
    internal val progress: PlayerProgressPolicy,
    internal val library: PlayerLibraryCoordinator,
    private val onEffectivePrefsResolved: (() -> Unit)? = null,
    internal val detailCache: WorkDetailCache? = null,
    internal val privateLibrary: PrivateLibraryAccess? = null,
) {
    internal val _seekPreviewFrame = MutableStateFlow<Bitmap?>(null)
    val seekPreviewFrame: StateFlow<Bitmap?> = _seekPreviewFrame.asStateFlow()

    internal var metadataEnrichJob: Job? = null
    internal var refreshStreamJob: Job? = null
    internal var sourceRetryJob: Job? = null
    internal var seekPreviewJob: Job? = null
    internal var seekPreviewRequests: Channel<Long>? = null
    internal var seekPreviewController: SeekPreviewController? = null
    internal var lastHandledEndedKey: String? = null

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
        else -> siteRegistry.record(siteId)?.descriptor?.displayName ?: siteId.value
    }

    fun hasVideoDownloadSource(siteId: SiteId?): Boolean =
        siteId != null && !siteId.isLocal && siteRegistry.record(siteId)?.videoSource != null

    fun usesAgeConfirmation(siteId: SiteId): Boolean =
        siteRegistry.record(siteId)?.authProvider?.mode == com.raven.app.core.sitespi.AuthMode.AgeConfirmation

    fun supportsChallengeVerification(siteId: SiteId): Boolean =
        !siteId.isLocal &&
            siteRegistry.record(siteId)?.descriptor?.hasCapability(com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION) == true

    /** Cancels work that is only valid for the previous media target. */
    fun cancelPendingWork() {
        metadataEnrichJob?.cancel()
        refreshStreamJob?.cancel()
        sourceRetryJob?.cancel()
        clearSeekPreviewFrame()
        lastHandledEndedKey = null
    }

    /**
     * Resolves the target in place: progress resume -> local import -> offline cache -> online
     * detail + stream playback. Progress is persisted by [progress] on the caller side.
     */
    suspend fun load(args: PlayerLaunchArgs, onPrepared: () -> Unit) {
        val explicitPosition = args.startPositionMs?.takeIf { it >= 0 }
        val savedProgress = if (explicitPosition == null) progress.progressFor(args.siteId, args.mediaId) else null
        val resumePositionMs = explicitPosition ?: progress.resumePositionOf(savedProgress)

        val launch = prepareLaunchSettings(args)
        val effectiveArgs = launch.args
        val appSettings = launch.settings
        session.latestAppSettings.value = appSettings
        session.effectivePlaybackPrefs.value = launch.preferences
        onEffectivePrefsResolved?.invoke()
        // P1-V1: Always synchronize normalized autoplay back to activeTarget before branching
        // so local/offline playback honors manual-play auto-fullscreen consistently with online.
        if (effectiveArgs != session.activeTarget.value) {
            session.activeTarget.value = effectiveArgs
        }
        playback.setPlaybackSpeed(launch.speed)
        playback.setVolumeBoostPercent(appSettings.volumeBoostPercent)

        // Branches 1 + 2: locally imported video, then offline downloaded video handle.
        if (tryLoadLocalOrOffline(args, effectiveArgs, resumePositionMs)) return onPrepared()

        // Branch 3: Online video detail + stream playback
        val plugin = siteRegistry.get(args.siteId)
        val videoSource = plugin?.videoSource
        if (videoSource == null) {
            session.localState.update {
                it.copy(
                    ui = it.ui.copy(
                        isLoadingDetail = false,
                        loadError = "当前站点暂不支持视频播放",
                    ),
                )
            }
            return
        }

        val cacheEligibility = if (detailCache != null && args.url.isNotBlank()) {
            resolveDetailCacheAccess(
                mediaId = args.mediaId,
                siteId = args.siteId,
                plugin = plugin,
                pluginVersion = siteRegistry.version(args.siteId),
                settings = appSettings,
                sessionStore = session.siteSessions,
                privateLibrary = privateLibrary,
                ioDispatcher = session.dispatchers.io,
            )
        } else null
        if (detailCache != null && cacheEligibility != null) {
            val cached = withContext(session.dispatchers.io) {
                detailCache.read(
                    siteId = args.siteId,
                    url = args.url,
                    authEpoch = cacheEligibility.authEpoch,
                    pluginVersion = cacheEligibility.pluginVersion,
                    incognito = cacheEligibility.incognito,
                    allowDisk = cacheEligibility.allowDisk,
                )
            }
            when (cached) {
                is WorkDetailCache.Hit.StreamFresh -> {
                    presentDetail(launch, cached.detail, resumePositionMs, explicitPosition == null && savedProgress == null)
                    onPrepared()
                    return
                }
                is WorkDetailCache.Hit.MetadataOnly -> {
                    session.localState.update {
                        it.copy(ui = it.ui.copy(detail = cached.detail, loadError = null))
                    }
                }
                null -> Unit
            }
        }

        onlineDetails(videoSource, args.url).collectIndexed { index, detail ->
            currentCoroutineContext().ensureActive()
            if (index == 0) {
                presentDetail(launch, detail, resumePositionMs, explicitPosition == null && savedProgress == null)
                onPrepared()
                persistWorkDetailCache(args, detail, cacheEligibility)
            } else {
                addDiscoveredStreams(detail)
                if (session.localState.value.ui.detail == detail) {
                    persistWorkDetailCache(args, detail, cacheEligibility)
                }
            }
        }
    }

    private suspend fun persistWorkDetailCache(
        args: PlayerLaunchArgs,
        detail: VideoDetail,
        eligibility: DetailCacheAccess?,
    ) {
        val cache = detailCache ?: return
        val ctx = eligibility ?: return
        withContext(session.dispatchers.io) {
            val current = resolveDetailCacheAccess(
                args.siteId, args.mediaId, siteRegistry.get(args.siteId), siteRegistry.version(args.siteId),
                preferencesRepository.currentSettings(), session.siteSessions, privateLibrary, session.dispatchers.io,
            )
            if (ctx != current && !current.incognito) return@withContext
            cache.write(
                siteId = args.siteId,
                url = args.url,
                authEpoch = ctx.authEpoch,
                pluginVersion = ctx.pluginVersion,
                detail = detail,
                incognito = current.incognito,
                allowDisk = ctx.allowDisk,
            )
        }
    }

    internal fun addDiscoveredStreams(detail: VideoDetail) {
        val previous = session.localState.value.ui.detail ?: return
        val target = session.activeTarget.value ?: return
        val engine = playback.state.value
        if (!engine.isInitialized || engine.isOffline || engine.siteId != target.siteId ||
            engine.mediaId != target.mediaId || engine.sourceUrl != target.url
        ) return
        if (engine.availableStreams != previous.streams ||
            previous.withPlaybackSources(detail.playbackSources).item != detail.item ||
            !detail.streams.containsAll(previous.streams)
        ) return
        if (detail.streams == previous.streams || playback.expandStreams(engine, detail.streams)) {
            session.localState.update { it.copy(ui = it.ui.copy(detail = detail)) }
        }
    }

    private suspend fun presentDetail(
        launch: PreparedLaunch,
        detail: VideoDetail,
        resumePositionMs: Long,
        checkResolvedProgress: Boolean,
    ) {
        val args = launch.args
        val resolvedMediaId = detail.item.id.ifBlank { args.mediaId }
        val resolvedUrl = detail.item.url.ifBlank { args.url }
        var effectiveResumeMs = resumePositionMs
        if (checkResolvedProgress && resolvedMediaId != args.mediaId) {
            val resolvedProgress = progress.progressFor(args.siteId, resolvedMediaId)
            effectiveResumeMs = progress.resumePositionOf(resolvedProgress)
        }
        val normalizedTarget = args.copy(mediaId = resolvedMediaId, url = resolvedUrl)
        if (normalizedTarget != session.activeTarget.value) {
            session.activeTarget.value = normalizedTarget
        }

        library.cacheDetailTags(args.siteId, resolvedMediaId, detail)
        val resumeNotice = if (effectiveResumeMs > 0L) {
            "已从 ${RavenFormatters.formatDurationMs(effectiveResumeMs)} 续播"
        } else {
            null
        }

        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    detail = detail,
                    loadError = null,
                    requiresAuth = false,
                    challengeRequired = false,
                    resumedFromMs = effectiveResumeMs.takeIf { pos -> pos > 0L },
                ),
                localNotice = resumeNotice,
            )
        }

        if (detail.streams.isEmpty()) {
            if (detail.externalPlayers.isEmpty()) {
                session.localState.update { it.copy(ui = it.ui.copy(loadError = "未找到可播放的视频流")) }
            } else if (detail.externalPlayers.any { it.url == detail.item.url && it.provider.isNotBlank() }) {
                session.localState.update {
                    it.copy(ui = it.ui.copy(loadError = detail.sourceFallbackMessage()))
                }
            } else {
                session.postNotice("当前页面未提供应用内播放源")
            }
            return
        }

        startOnlinePlayback(
            sourceSiteId = args.siteId,
            target = normalizedTarget,
            detail = detail,
            preferredQuality = launch.preferences.preferredQuality.ifBlank { launch.settings.preferredQuality },
            startPositionMs = effectiveResumeMs,
            settings = launch.settings,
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
                            ui = it.ui.copy(
                                isLoadingDetail = false,
                                loadError = "该视频尚未完成离线下载，无法在纯离线模式下播放",
                            ),
                        )
                    }
                    return true
                }
            }
        }
        return false
    }
}
