package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.TagRef

/**
 * Pure UI-state assembly extracted from [PlayerViewModel]: merges the player engine snapshot,
 * session-local state, personal-library bindings and app settings into one immutable [PlayerUiState]
 * (including tag translation/block filtering and related-video ranking).
 */
internal fun buildPlayerUiState(
    target: PlayerLaunchArgs?,
    local: PlayerLocalState,
    personal: PlayerPersonalBindings,
    appSettings: AppSettings,
    engine: PlayerEngineState,
    queueSession: PlaybackQueueSession?,
    tagDictionary: TagDictionary,
    matchesBlockedTerm: (TagRef, String) -> Boolean,
): PlayerUiState {
    val detail = local.detail
    val detailItem = detail?.item
    val title = detailItem?.title?.takeIf { it.isNotBlank() }
        ?: target?.title?.takeIf { it.isNotBlank() }
        ?: target?.mediaId.orEmpty()
    val coverUrl = detailItem?.coverUrl?.takeIf { it.isNotBlank() }
        ?: target?.coverUrl.orEmpty()
    val url = detailItem?.url?.takeIf { it.isNotBlank() }
        ?: target?.url.orEmpty()

    val activePrefs = personal.playbackPreferences
    val effectiveSpeed = (local.sessionUserSpeed ?: activePrefs.defaultSpeed)
        .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)

    val authors: List<AuthorRef> = buildList {
        detail?.authors?.forEach { add(it) }
        detailItem?.author?.let { single ->
            if (none { it.id == single.id && it.name == single.name }) add(single)
        }
    }

    val mapTags: (List<TagRef>) -> List<PlayerTagDisplay> = { source ->
        source.map { tag ->
            val slug = tag.slug.trim().lowercase()
            val translated = if (appSettings.translateTags) {
                tagDictionary.translate(tag.slug, tag.namespace)
                    ?: tagDictionary.translate(tag.label, tag.namespace)
            } else {
                null
            }
            val fallback = tag.label.ifBlank { tag.slug }
            PlayerTagDisplay(
                tag = tag,
                displayLabel = translated ?: fallback,
                translatedLabel = translated,
                isSubscribed = slug in personal.subscribedTagSlugs,
                isBlocked = personal.blockedTerms.any { matchesBlockedTerm(tag, it) },
            )
        }
    }

    val primaryDownload = personal.downloads
        .sortedByDescending { it.updatedAt }
        .firstOrNull { it.status != DownloadStatus.CANCELLED }
    val isDownloaded = personal.downloads.any { it.status == DownloadStatus.COMPLETED }

    val activeQueue = if (target != null && !target.queueToken.isNullOrBlank()) {
        val matched = queueSession?.takeIf { session ->
            session.token == target.queueToken &&
                session.currentItem?.siteId == target.siteId &&
                session.currentItem?.id == target.mediaId
        }
        matched?.let { session ->
            PlayerQueueUiState(
                token = session.token,
                title = session.title,
                currentIndex = session.currentIndex,
                items = session.items,
                totalCount = session.items.size,
                nextItem = session.nextItem,
                remainingCount = session.remainingCount,
                offlineOnly = session.offlineOnly,
                autoContinueEnabled = appSettings.autoContinueQueue,
                autoContinueCountdownActive = local.autoContinueDeadlineElapsedMs != null,
                autoContinueRemainingMs = local.autoContinueRemainingMs,
            )
        }
    } else {
        null
    }

    val filteredRelated = rankPlayerRelatedVideos(
        detail = detail,
        title = title,
        authors = authors,
        blockedTerms = personal.blockedTerms,
        tagDictionary = tagDictionary,
        cachedTagsByKey = personal.cachedTagsByKey,
        likedTagWeights = personal.likedTagWeights,
    )

    val combinedNotice = engine.lastNotice ?: local.localNotice
    val currentEngine = engine.isInitialized && target != null &&
        engine.siteId == target.siteId && engine.mediaId == target.mediaId

    return PlayerUiState(
        launchArgs = target,
        siteId = target?.siteId,
        siteDisplayName = local.siteDisplayName,
        mediaId = target?.mediaId.orEmpty(),
        url = url,
        title = title,
        coverUrl = coverUrl,
        isLoadingDetail = local.isLoadingDetail,
        detail = detail,
        loadError = local.loadError,
        requiresAuth = local.requiresAuth,
        isInitialized = engine.isInitialized,
        isPlaying = engine.isPlaying,
        playWhenReady = engine.playWhenReady,
        isBuffering = engine.isBuffering,
        isEnded = engine.isEnded,
        positionMs = engine.positionMs,
        bufferedPositionMs = engine.bufferedPositionMs,
        durationMs = engine.durationMs,
        videoWidth = engine.videoWidth,
        videoHeight = engine.videoHeight,
        isVideoFrameReady = engine.isVideoFrameReady,
        videoRecoveryGeneration = engine.videoRecoveryGeneration,
        currentStream = engine.currentStream,
        availableStreams = engine.availableStreams.ifEmpty { detail?.streams.orEmpty() },
        isOffline = engine.isOffline,
        isLocal = engine.isLocal,
        hasSeekPreview = local.hasSeekPreview,
        playbackError = engine.errorMessage,
        isRefreshingExpiredStream = local.isRefreshingExpiredStream,
        hasRefreshedExpiredStream = engine.hasRefreshedExpiredStream,
        autoDowngradeCount = engine.autoDowngradeCount,
        playbackPreferences = activePrefs,
        sessionUserSpeed = local.sessionUserSpeed,
        effectivePlaybackSpeed = effectiveSpeed,
        isTemporarySpeedActive = local.isTemporarySpeedActive,
        temporarySpeedValue = local.temporarySpeedValue,
        translateTags = appSettings.translateTags,
        blockTagsGlobally = appSettings.blockTagsGlobally,
        reduceTransparency = appSettings.reduceTransparency,
        backgroundAudioPlayback = appSettings.backgroundAudioPlayback,
        audioTracks = engine.audioTracks,
        subtitleTracks = engine.subtitleTracks,
        canLoadExternalSubtitle = currentEngine,
        externalSubtitleLabel = engine.externalSubtitleLabel.takeIf { currentEngine },
        externalSubtitleSelected = currentEngine && engine.externalSubtitleSelected,
        subtitlesEnabled = engine.subtitlesEnabled,
        shelves = personal.shelves,
        containingShelfIds = personal.containingShelfIds,
        castDevices = local.castDevices,
        isScanningCast = local.isScanningCast,
        activeCastDevice = local.activeCastDevice,
        loopRange = if (currentEngine) engine.loopRange else VideoLoopRange.NONE,
        sleepTimer = PlayerSleepTimerState(
            isActive = local.sleepTimerDeadlineElapsedMs != null,
            durationMinutes = local.sleepTimerDurationMinutes ?: 0,
            remainingMs = local.sleepTimerRemainingMs,
        ),
        isLocked = local.isLocked,
        isFullscreen = local.isFullscreen,
        resumedFromMs = local.resumedFromMs,
        noticeMessage = combinedNotice,
        inWatchLater = personal.inWatchLater,
        isFavorite = personal.isFavorite,
        isLiked = personal.isLiked,
        downloadStatus = primaryDownload?.status,
        downloadProgress = primaryDownload?.progressFraction ?: 0f,
        isOfflineDownloaded = isDownloaded || engine.isOffline,
        authors = authors,
        tags = mapTags(detail?.tags.orEmpty()),
        characters = mapTags(detail?.characters.orEmpty()),
        categories = mapTags(detail?.categories.orEmpty()),
        comments = detail?.comments.orEmpty(),
        timeBookmarks = personal.timeBookmarks,
        relatedItems = filteredRelated,
        externalPlayers = detail?.externalPlayers.orEmpty(),
        queue = activeQueue,
    )
}
