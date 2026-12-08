package com.raven.app.feature.player

import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem

internal data class PlayerQueueNavigation(
    val id: Long,
    val effect: PlayerSideEffect.QueueNavigation,
    val selection: PlayerQueueSelection,
)

internal data class PlayerQueueSelection(
    val item: MediaItem,
    val target: PlayerLaunchArgs,
    val previous: PlaybackQueueSession,
    val index: Int,
    val removeCurrent: Boolean,
)
