package com.raven.app.feature.player

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.PlaybackQueueSession

/**
 * Projects the active [PlaybackQueueSession] into [PlayerQueueUiState], applying the session-level
 * repeat/shuffle policy so the ended overlay and auto-continue countdown agree with what
 * `PlayerQueueController.advance()` will actually do next.
 */
internal fun buildPlayerQueueUiState(
    target: PlayerLaunchArgs?,
    queueSession: PlaybackQueueSession?,
    local: PlayerLocalState,
    appSettings: AppSettings,
): PlayerQueueUiState? {
    if (target == null || target.queueToken.isNullOrBlank()) return null
    val session = queueSession?.takeIf { candidate ->
        candidate.token == target.queueToken &&
            candidate.currentItem?.siteId == target.siteId &&
            candidate.currentItem?.id == target.mediaId
    } ?: return null
    val repeatMode = local.queueRepeatMode
    val shuffle = local.queueShuffle
    val nextItem = when {
        repeatMode == QueueRepeatMode.ONE -> null
        session.nextItem != null -> session.nextItem
        repeatMode == QueueRepeatMode.ALL && session.items.size > 1 -> session.items.first()
        else -> null
    }
    return PlayerQueueUiState(
        token = session.token,
        title = session.title,
        currentIndex = session.currentIndex,
        items = session.items,
        totalCount = session.items.size,
        nextItem = nextItem,
        remainingCount = session.remainingCount,
        offlineOnly = session.offlineOnly,
        repeatMode = repeatMode,
        shuffle = shuffle,
        autoContinueEnabled = appSettings.autoContinueQueue,
        autoContinueCountdownActive = local.autoContinueDeadlineElapsedMs != null,
        autoContinueRemainingMs = local.autoContinueRemainingMs,
    )
}
