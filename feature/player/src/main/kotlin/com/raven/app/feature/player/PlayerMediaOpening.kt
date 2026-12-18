package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PlayerMediaOpening(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val mediaLoader: PlayerMediaLoader,
    private val progressPolicy: PlayerProgressPolicy,
    private val queue: PlayerQueueController,
    private val cast: PlayerCastController,
    private val subtitles: PlayerSubtitles,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    private var loadJob: Job? = null
    private var originJob: Job? = null
    private val activeTarget = session.activeTarget
    private val localState = session.localState

    fun canOpenMedia(siteId: SiteId, mediaId: String): Boolean =
        privateLibrary == null || privateLibrary.snapshot()?.allowsMedia(siteId, mediaId) == true

    fun open(
        args: PlayerLaunchArgs,
        forceReload: Boolean,
        flushSameTargetFirst: Boolean = false,
        queueSelection: PlayerQueueSelection? = null,
    ) {
        if (!canOpenMedia(args.siteId, args.mediaId)) {
            if (queueSelection != null) queue.clearInPlace(queueSelection)
            session.postNotice("请先解锁私密空间")
            return
        }
        val previousTarget = activeTarget.value
        if (!forceReload && previousTarget == args && !localState.value.hasLoadFailure) {
            return
        }

        if (queueSelection == null) queue.clearInPlace()
        queue.cancelPendingNavigation()
        queue.clearCountdown()
        val switchingMedia = previousTarget != null && previousTarget.compositeKey != args.compositeKey
        // Clear the old source's error before it can affect the new load.
        if (switchingMedia) {
            playback.pause()
            playback.clearLoop()
            playback.clearPlaybackError()
            subtitles.resetOffset()
            cast.stop(showMessage = false)
        }
        loadJob?.cancel()
        subtitles.cancel()
        mediaLoader.cancelPendingWork()

        loadJob = session.scope.launch {
            try {
                if (previousTarget != null && (switchingMedia || flushSameTargetFirst)) {
                    try {
                        progressPolicy.flush(previousTarget)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (error: Exception) {
                        RavenLog.w("Player", "Unable to save previous playback progress (${error.javaClass.simpleName})")
                    }
                }
                mediaLoader.closeSeekPreview()
                progressPolicy.reset()

                val normalizedArgs = mediaLoader.normalizeArgs(args)
                if (!canOpenMedia(normalizedArgs.siteId, normalizedArgs.mediaId)) {
                    session.postNotice("请先解锁私密空间")
                    return@launch
                }
                val siteDisplay = mediaLoader.siteDisplayName(normalizedArgs.siteId)
                val supportsChallenge = mediaLoader.supportsChallengeVerification(normalizedArgs.siteId)
                if (previousTarget?.siteId != normalizedArgs.siteId) {
                    session.effectivePlaybackPrefs.value = PlaybackPreferences(siteId = normalizedArgs.siteId)
                }
                if (queueSelection != null && !queue.commitInPlace(queueSelection)) return@launch
                val hasAccountList = mediaLoader.siteRegistry.record(normalizedArgs.siteId)?.descriptor?.hasAccountWatchLater == true
                val origin = normalizedArgs.watchLaterEpoch?.takeIf {
                    hasAccountList && it == session.siteSessions?.authEpoch(normalizedArgs.siteId)
                }
                activeTarget.value = normalizedArgs
                localState.update { state ->
                    state.copy(
                        ui = state.ui.copy(
                            isLoadingDetail = true,
                            workLayout = WorkLayout.Default,
                            commentSource = null,
                            localCommentLikes = false,
                            detail = null,
                            loadError = null,
                            isLocalVideoMissing = false,
                            requiresAuth = false,
                            challengeRequired = false,
                            supportsChallengeVerification = supportsChallenge,
                            ageConfirmation = mediaLoader.usesAgeConfirmation(normalizedArgs.siteId),
                            siteDisplayName = siteDisplay,
                            hasAccountWatchLater = hasAccountList,
                            watchLaterOriginEpoch = origin,
                            isTemporarySpeedActive = false,
                            isTemporarySpeedLocked = false,
                            resumedFromMs = null,
                            hasSeekPreview = false,
                            isRefreshingExpiredStream = false,
                            activeCastDevice = null,
                            activeSkipRule = if (switchingMedia) null else state.ui.activeSkipRule,
                            activeSkipSeriesKey = if (switchingMedia) "" else state.ui.activeSkipSeriesKey,
                        ),
                        localNotice = null,
                        autoFullscreenTriggeredForKey = null,
                        activeSkipPrompt = null,
                        activeDowngradePrompt = null,
                        downgradePromptStreamUrl = null,
                        downgradePromptRecoveredAtElapsedMs = null,
                        declinedDowngradeStreamKey = if (switchingMedia) null else state.declinedDowngradeStreamKey,
                        dismissedIntroForKey = if (switchingMedia) null else state.dismissedIntroForKey,
                        dismissedOutroForKey = if (switchingMedia) null else state.dismissedOutroForKey,
                        autoSkippedIntroForKey = if (switchingMedia) null else state.autoSkippedIntroForKey,
                    )
                }
                launch(session.dispatchers.io) { loadWorkFeatures(normalizedArgs) }
                observeOrigin(normalizedArgs.siteId, origin)
                mediaLoader.load(normalizedArgs) {
                    if (queueSelection != null) queue.clearInPlace(queueSelection)
                    if (!session.latestAppSettings.value.isIncognitoForSite(normalizedArgs.siteId) && !localState.value.hasLoadFailure) {
                        activeTarget.value?.let { subtitles.loadExternalSubtitle(it, null) }
                    }
                }
            } finally {
                if (queueSelection != null) queue.clearInPlace(queueSelection)
            }
        }
    }

    private suspend fun loadWorkFeatures(args: PlayerLaunchArgs) {
        val features = suspendRunCatching {
            mediaLoader.siteRegistry.record(args.siteId)?.workFeatures()
        }.onFailure {
            RavenLog.w("Player", "Cannot inspect work features (${it.javaClass.simpleName})")
        }.getOrNull() ?: return
        val comments = features.comments?.takeUnless { args.offlineOnly }?.let { source ->
            WorkCommentSource { url, offset ->
                withContext(session.dispatchers.io) { source.loadComments(url, offset) }
            }
        }
        localState.update { state ->
            if (activeTarget.value?.compositeKey != args.compositeKey) return@update state
            state.copy(ui = state.ui.copy(
                workLayout = features.layout,
                commentSource = comments,
                localCommentLikes = features.interactions?.options?.localLikes == true,
            ))
        }
    }

    private fun observeOrigin(siteId: SiteId, epoch: Long?) {
        originJob?.cancel()
        val store = session.siteSessions ?: return
        if (epoch == null) return
        originJob = session.scope.launch {
            store.authEpochFlow(siteId).first { it != epoch }
            localState.update { it.copy(ui = it.ui.copy(watchLaterOriginEpoch = null)) }
        }
    }

    fun retryLoad() {
        val target = activeTarget.value ?: return
        playback.clearPlaybackError()
        open(target.copy(startPositionMs = null), forceReload = true, flushSameTargetFirst = true)
    }

    fun selectRelatedVideo(item: MediaItem) {
        if (!item.kind.isVideo) return
        val nextArgs = PlayerLaunchArgs.fromMediaItem(
            item = item,
            autoplay = true,
            offlineOnly = false,
            queueToken = null,
        )
        open(nextArgs, forceReload = true)
    }

    fun cancel() {
        originJob?.cancel()
        queue.clearInPlace()
        loadJob?.cancel()
    }
}
