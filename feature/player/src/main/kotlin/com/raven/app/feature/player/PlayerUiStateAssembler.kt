package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail

/**
 * Pure UI-state assembly extracted from [PlayerViewModel]: merges the player engine snapshot,
 * session-local state, personal-library bindings and app settings into one immutable [PlayerUiState]
 * (including tag translation and related-video ranking).
 */
internal fun buildPlayerUiState(
    target: PlayerLaunchArgs?,
    local: PlayerLocalState,
    personal: PlayerPersonalBindings,
    appSettings: AppSettings,
    engine: PlayerEngineState,
    queueSession: PlaybackQueueSession?,
    tagDictionary: TagDictionary,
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

    val relatedItems = rankPlayerRelatedVideos(
        detail = detail,
        title = title,
        authors = authors,
        cachedTagsByKey = personal.cachedTagsByKey,
        likedTagWeights = personal.likedTagWeights,
    )

    val currentEngine = !local.isLocalVideoMissing && engine.isInitialized && target != null &&
        engine.siteId == target.siteId && engine.mediaId == target.mediaId
    val combinedNotice = (if (currentEngine) engine.lastNotice else null) ?: local.localNotice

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
        isLocalVideoMissing = local.isLocalVideoMissing,
        requiresAuth = local.requiresAuth,
        challengeRequired = local.challengeRequired,
        supportsChallengeVerification = local.supportsChallengeVerification,
        isInitialized = currentEngine,
        isPlaying = currentEngine && engine.isPlaying,
        playWhenReady = currentEngine && engine.playWhenReady,
        isBuffering = currentEngine && engine.isBuffering,
        isEnded = currentEngine && engine.isEnded,
        positionMs = if (currentEngine) engine.positionMs else 0L,
        bufferedPositionMs = if (currentEngine) engine.bufferedPositionMs else 0L,
        durationMs = if (currentEngine) engine.durationMs else 0L,
        videoWidth = if (currentEngine) engine.videoWidth else 0,
        videoHeight = if (currentEngine) engine.videoHeight else 0,
        isVideoFrameReady = currentEngine && engine.isVideoFrameReady,
        videoRecoveryGeneration = if (currentEngine) engine.videoRecoveryGeneration else 0L,
        currentStream = if (currentEngine) engine.currentStream else null,
        availableStreams = (if (currentEngine) engine.availableStreams else emptyList()).ifEmpty { detail?.streams.orEmpty() },
        isOffline = currentEngine && engine.isOffline,
        isLocal = currentEngine && engine.isLocal,
        hasSeekPreview = local.hasSeekPreview,
        playbackError = if (currentEngine) engine.errorMessage else null,
        isRefreshingExpiredStream = local.isRefreshingExpiredStream,
        hasRefreshedExpiredStream = currentEngine && engine.hasRefreshedExpiredStream,
        autoDowngradeCount = if (currentEngine) engine.autoDowngradeCount else 0,
        playbackPreferences = activePrefs,
        sessionUserSpeed = local.sessionUserSpeed,
        effectivePlaybackSpeed = effectiveSpeed,
        isTemporarySpeedActive = local.isTemporarySpeedActive,
        isTemporarySpeedLocked = local.isTemporarySpeedLocked,
        temporarySpeedValue = local.temporarySpeedValue,
        translateTags = appSettings.translateTags,
        reduceTransparency = appSettings.reduceTransparency,
        backgroundAudioPlayback = appSettings.backgroundAudioPlayback,
        subtitleFontScale = appSettings.subtitleFontScale,
        subtitleBottomMarginFraction = appSettings.subtitleBottomMarginFraction,
        subtitleStrokeAlpha = appSettings.subtitleStrokeAlpha,
        defaultResizeMode = appSettings.defaultResizeMode,
        volumeBoostPercent = appSettings.volumeBoostPercent,
        activeSkipRule = local.activeSkipRule,
        activeSkipSeriesKey = local.activeSkipSeriesKey,
        activeSkipPrompt = if (currentEngine) local.activeSkipPrompt else null,
        audioTracks = if (currentEngine) engine.audioTracks else emptyList(),
        subtitleTracks = if (currentEngine) engine.subtitleTracks else emptyList(),
        canLoadExternalSubtitle = currentEngine,
        externalSubtitleLabel = engine.externalSubtitleLabel.takeIf { currentEngine },
        externalSubtitleSelected = currentEngine && engine.externalSubtitleSelected,
        subtitlesEnabled = currentEngine && engine.subtitlesEnabled,
        shelves = personal.shelves,
        containingShelfIds = personal.containingShelfIds,
        castDevices = local.castDevices,
        isScanningCast = local.isScanningCast,
        activeCastDevice = local.activeCastDevice,
        castIsPlaying = local.castIsPlaying,
        castVolumePercent = local.castVolumePercent,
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
        isOfflineDownloaded = isDownloaded || (currentEngine && engine.isOffline),
        authors = authors,
        tags = mapTags(detail?.tags.orEmpty()),
        characters = mapTags(detail?.characters.orEmpty()),
        categories = mapTags(detail?.categories.orEmpty()),
        comments = detail?.comments.orEmpty(),
        timeBookmarks = personal.timeBookmarks,
        relatedItems = relatedItems,
        externalPlayers = detail?.externalPlayers.orEmpty(),
        queue = activeQueue,
    )
}

/** Ranks related videos using cached tags and the viewer's liked-tag weights. */
private fun rankPlayerRelatedVideos(
    detail: VideoDetail?,
    title: String,
    authors: List<AuthorRef>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    likedTagWeights: List<LikedTagWeight>,
): List<MediaItem> {
    if (detail == null) return emptyList()
    return if (detail.related.size > 1) {
        LikeRecommendationEngine.rankSimilarWorks(
            sourceTitle = title,
            sourceAuthors = authors.map { it.name },
            sourceTags = detail.tags + detail.characters + detail.categories + detail.item.tags,
            sourceCompositeKey = detail.item.compositeKey,
            sourceMediaId = detail.item.id,
            candidates = detail.related,
            cachedTagsByKey = cachedTagsByKey,
            likedTagWeights = likedTagWeights,
            limit = 20,
        )
    } else {
        detail.related
    }
}
