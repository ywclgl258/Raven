package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.domain.SimilarWorkQuery
import com.raven.app.core.database.domain.SimilarWorkSignals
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
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.hasEpisodes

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
    val detail = local.ui.detail
    val detailItem = detail?.item
    val header = resolveHeader(target, detailItem)
    val title = header.title
    val coverUrl = header.coverUrl
    val url = header.url

    val activePrefs = personal.playbackPreferences
    val effectiveSpeed = (local.ui.sessionUserSpeed ?: activePrefs.defaultSpeed)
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

    val currentEngine = !local.ui.isLocalVideoMissing && engine.isInitialized && target != null &&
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
    val engineDowngradePrompt = resolveActiveDowngradePrompt(
        target = target,
        local = local,
        engine = engine,
        currentEngine = currentEngine,
        engineOffline = engineOffline,
        engineCurrentStream = engineCurrentStream,
    )
    val combinedNotice = engine.lastNotice.takeIfActive(currentEngine, null) ?: local.localNotice
    return PlayerUiState(
        launchArgs = if (target?.watchLaterEpoch == local.ui.watchLaterOriginEpoch) target else target?.copy(watchLaterOrigin = null),
        local = local.ui,
        siteId = target?.siteId,
        mediaId = target?.mediaId.orEmpty(),
        url = url,
        title = title,
        coverUrl = coverUrl,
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
        playbackError = enginePlaybackError,
        hasRefreshedExpiredStream = currentEngine && engine.hasRefreshedExpiredStream,
        autoDowngradeCount = engineAutoDowngradeCount,
        playbackPreferences = activePrefs,
        effectivePlaybackSpeed = effectiveSpeed,
        translateTags = appSettings.translateTags,
        reduceTransparency = appSettings.reduceTransparency,
        backgroundAudioPlayback = appSettings.backgroundAudioPlayback,
        subtitleFontScale = appSettings.subtitleFontScale,
        subtitleBottomMarginFraction = appSettings.subtitleBottomMarginFraction,
        subtitleStrokeAlpha = appSettings.subtitleStrokeAlpha,
        defaultResizeMode = appSettings.defaultResizeMode,
        volumeBoostPercent = appSettings.volumeBoostPercent,
        activeSkipPrompt = engineSkipPrompt,
        activeDowngradePrompt = engineDowngradePrompt,
        audioTracks = engineAudioTracks,
        subtitleTracks = engineSubtitleTracks,
        canLoadExternalSubtitle = currentEngine,
        externalSubtitleLabel = engineExternalSubtitleLabel,
        externalSubtitleSelected = currentEngine && engine.externalSubtitleSelected,
        subtitlesEnabled = currentEngine && engine.subtitlesEnabled,
        shelves = personal.shelves,
        containingShelfIds = personal.containingShelfIds,
        loopRange = engineLoopRange,
        sleepTimer = PlayerSleepTimerState(
            isActive = local.sleepTimerDeadlineElapsedMs != null,
            durationMinutes = local.sleepTimerDurationMinutes ?: 0,
            remainingMs = local.sleepTimerRemainingMs,
        ),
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
    if (detail == null || detail.hasEpisodes) return emptyList()
    return if (detail.related.size > 1) {
        LikeRecommendationEngine.rankSimilarWorks(
            query = SimilarWorkQuery(
                sourceTitle = title,
                sourceAuthors = authors.map { it.name },
                sourceTags = detail.tags + detail.characters + detail.categories + detail.item.tags,
                sourceCompositeKey = detail.item.compositeKey,
                sourceMediaId = detail.item.id,
                candidates = detail.related,
                limit = 20,
            ),
            signals = SimilarWorkSignals(
                cachedTagsByKey = cachedTagsByKey,
                likedTagWeights = likedTagWeights,
            ),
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

private val relationLabels = mapOf("series" to "系列", "label" to "厂牌", "maker" to "片商")

internal fun playerRelationLabel(tag: TagRef, label: String): String {
    val prefix = relationLabels[tag.namespace]?.takeIf { tag.url.isNotBlank() } ?: return label
    return "$prefix · $label"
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
        displayLabel = playerRelationLabel(tag, TagDisplayText.display(translated ?: tag.label.ifBlank { tag.slug }, tag.namespace)),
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
private fun <T> T.takeIfActive(active: Boolean, fallback: T): T = if (active) this else fallback

private fun resolveActiveDowngradePrompt(
    target: PlayerLaunchArgs?,
    local: PlayerLocalState,
    engine: PlayerEngineState,
    currentEngine: Boolean,
    engineOffline: Boolean,
    engineCurrentStream: VideoStream?,
): ActiveDowngradePrompt? {
    val localPrompt = local.activeDowngradePrompt
        .takeIfActive(currentEngine, null)
        ?.takeIf { !engineOffline && !engine.isLocal && engineCurrentStream?.url == local.downgradePromptStreamUrl }
    if (localPrompt != null) return localPrompt
    if (!currentEngine || engineOffline || engine.isLocal || engineCurrentStream == null) return null
    val pending = engine.pendingDowngrade ?: return null
    if (target != null && local.declinedDowngradeStreamKey == "${target.compositeKey}:${engineCurrentStream.url}") {
        return null
    }
    return ActiveDowngradePrompt(
        targetStream = pending.stream,
        currentQualityLabel = engineCurrentStream.label.ifBlank { engineCurrentStream.quality },
        targetQualityLabel = pending.stream.label.ifBlank { pending.stream.quality },
        reasonLabel = pending.reason,
    )
}
