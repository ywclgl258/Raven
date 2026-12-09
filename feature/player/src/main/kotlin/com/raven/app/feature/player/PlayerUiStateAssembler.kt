package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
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
    val header = resolveHeader(target, detailItem)
    val title = header.title
    val coverUrl = header.coverUrl
    val url = header.url

    val activePrefs = personal.playbackPreferences
    val effectiveSpeed = (local.sessionUserSpeed ?: activePrefs.defaultSpeed)
        .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)

    val authors = mergeAuthors(detail, detailItem)

    val mapTags: (List<TagRef>) -> List<PlayerTagDisplay> = { source ->
        mapPlayerTags(source, appSettings, tagDictionary, personal)
    }
    val downloadSlice = downloadSlice(personal)
    val primaryDownload = downloadSlice.primary
    val isDownloaded = downloadSlice.isDownloaded

    val activeQueue = buildPlayerQueueUiState(target, queueSession, local, appSettings)

    val relatedItems = rankPlayerRelatedVideos(
        detail = detail,
        title = title,
        authors = authors,
        cachedTagsByKey = personal.cachedTagsByKey,
        likedTagWeights = personal.likedTagWeights,
    )

    val currentEngine = !local.isLocalVideoMissing && engine.isInitialized && target != null &&
        engine.siteId == target.siteId && engine.mediaId == target.mediaId
    // Engine snapshot is only trusted while it belongs to the open media; otherwise fall back to
    // neutral values. Grouping them here keeps the state mapping below branch-free.
    val enginePositionMs = engine.positionMs.takeIfActive(currentEngine, 0L)
    val engineBufferedMs = engine.bufferedPositionMs.takeIfActive(currentEngine, 0L)
    val engineDurationMs = engine.durationMs.takeIfActive(currentEngine, 0L)
    val engineVideoWidth = engine.videoWidth.takeIfActive(currentEngine, 0)
    val engineVideoHeight = engine.videoHeight.takeIfActive(currentEngine, 0)
    val engineRecoveryGeneration = engine.videoRecoveryGeneration.takeIfActive(currentEngine, 0L)
    val enginePlaybackError = engine.errorMessage.takeIfActive(currentEngine, null)
    val engineAutoDowngradeCount = engine.autoDowngradeCount.takeIfActive(currentEngine, 0)
    val engineCurrentStream = engine.currentStream.takeIfActive(currentEngine, null)
    val engineStreams = if (currentEngine) engine.availableStreams else emptyList()
    val engineAudioTracks = if (currentEngine) engine.audioTracks else emptyList()
    val engineSubtitleTracks = if (currentEngine) engine.subtitleTracks else emptyList()
    val engineExternalSubtitleLabel = engine.externalSubtitleLabel.takeIf { currentEngine }
    val engineLoopRange = engine.loopRange.takeIfActive(currentEngine, VideoLoopRange.NONE)
    val engineSkipPrompt = local.activeSkipPrompt.takeIfActive(currentEngine, null)
    val engineOffline = currentEngine && engine.isOffline
    val combinedNotice = engine.lastNotice.takeIfActive(currentEngine, null) ?: local.localNotice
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
        positionMs = enginePositionMs,
        bufferedPositionMs = engineBufferedMs,
        durationMs = engineDurationMs,
        videoWidth = engineVideoWidth,
        videoHeight = engineVideoHeight,
        isVideoFrameReady = currentEngine && engine.isVideoFrameReady,
        videoRecoveryGeneration = engineRecoveryGeneration,
        currentStream = engineCurrentStream,
        availableStreams = engineStreams.ifEmpty { detail?.streams.orEmpty() },
        isOffline = engineOffline,
        isLocal = currentEngine && engine.isLocal,
        hasSeekPreview = local.hasSeekPreview,
        playbackError = enginePlaybackError,
        isRefreshingExpiredStream = local.isRefreshingExpiredStream,
        hasRefreshedExpiredStream = currentEngine && engine.hasRefreshedExpiredStream,
        autoDowngradeCount = engineAutoDowngradeCount,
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
        activeSkipPrompt = engineSkipPrompt,
        audioTracks = engineAudioTracks,
        subtitleTracks = engineSubtitleTracks,
        canLoadExternalSubtitle = currentEngine,
        externalSubtitleLabel = engineExternalSubtitleLabel,
        externalSubtitleSelected = currentEngine && engine.externalSubtitleSelected,
        subtitlesEnabled = currentEngine && engine.subtitlesEnabled,
        shelves = personal.shelves,
        containingShelfIds = personal.containingShelfIds,
        castDevices = local.castDevices,
        isScanningCast = local.isScanningCast,
        activeCastDevice = local.activeCastDevice,
        castIsPlaying = local.castIsPlaying,
        castVolumePercent = local.castVolumePercent,
        loopRange = engineLoopRange,
        sleepTimer = PlayerSleepTimerState(
            isActive = local.sleepTimerDeadlineElapsedMs != null,
            durationMinutes = local.sleepTimerDurationMinutes ?: 0,
            remainingMs = local.sleepTimerRemainingMs,
        ),
        isLocked = local.isLocked,
        isFullscreen = local.isFullscreen,
        orientationLock = local.orientationLock,
        showDiagnosticsHud = local.showDiagnosticsHud,
        resumedFromMs = local.resumedFromMs,
        noticeMessage = combinedNotice,
        inWatchLater = personal.inWatchLater,
        isFavorite = personal.isFavorite,
        isLiked = personal.isLiked,
        downloadStatus = primaryDownload?.status,
        downloadProgress = primaryDownload?.progressFraction ?: 0f,
        isOfflineDownloaded = isDownloaded || engineOffline,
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

/** Title / cover / url fall back from the loaded detail to the launch arguments, then to defaults. */
private class PlayerHeader(val title: String, val coverUrl: String, val url: String)

private fun resolveHeader(target: PlayerLaunchArgs?, detailItem: MediaItem?): PlayerHeader {
    val title = detailItem?.title?.takeIf { it.isNotBlank() }
        ?: target?.title?.takeIf { it.isNotBlank() }
        ?: target?.mediaId.orEmpty()
    val coverUrl = detailItem?.coverUrl?.takeIf { it.isNotBlank() } ?: target?.coverUrl.orEmpty()
    val url = detailItem?.url?.takeIf { it.isNotBlank() } ?: target?.url.orEmpty()
    return PlayerHeader(title, coverUrl, url)
}

/** Author list from the detail plus the item's single author, de-duplicated by id + name. */
private fun mergeAuthors(detail: VideoDetail?, detailItem: MediaItem?): List<AuthorRef> = buildList {
    detail?.authors?.forEach { add(it) }
    detailItem?.author?.let { single ->
        if (none { it.id == single.id && it.name == single.name }) add(single)
    }
}

private fun mapPlayerTags(
    source: List<TagRef>,
    appSettings: AppSettings,
    tagDictionary: TagDictionary,
    personal: PlayerPersonalBindings,
): List<PlayerTagDisplay> = source.map { tag ->
    val slug = tag.slug.trim().lowercase()
    val translated = if (appSettings.translateTags) {
        tagDictionary.translate(tag.slug, tag.namespace)
            ?: tagDictionary.translate(tag.label, tag.namespace)
    } else {
        null
    }
    PlayerTagDisplay(
        tag = tag,
        displayLabel = translated ?: tag.label.ifBlank { tag.slug },
        translatedLabel = translated,
        isSubscribed = slug in personal.subscribedTagSlugs,
    )
}

/** Most recent non-cancelled download plus whether any download completed. */
private class DownloadSlice(val primary: DownloadItem?, val isDownloaded: Boolean)

private fun downloadSlice(personal: PlayerPersonalBindings): DownloadSlice = DownloadSlice(
    primary = personal.downloads
        .sortedByDescending { it.updatedAt }
        .firstOrNull { it.status != DownloadStatus.CANCELLED },
    isDownloaded = personal.downloads.any { it.status == DownloadStatus.COMPLETED },
)

/** Returns [this] only while [active], otherwise the neutral [fallback]. */
private inline fun <T> T.takeIfActive(active: Boolean, fallback: T): T = if (active) this else fallback
