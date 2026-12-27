package com.raven.app.feature.player

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TimeBookmark

/**
 * Single-screen modal bottom sheets hosted by [VideoPlayerScreen] (zero chained modal dialogs).
 */
sealed interface PlayerSheet {
    data object Settings : PlayerSheet
    data object Speed : PlayerSheet
    data class SeekTime(val initialPositionMs: Long) : PlayerSheet
    data object Quality : PlayerSheet
    data object Tracks : PlayerSheet
    data object Picture : PlayerSheet
    data object AbLoop : PlayerSheet
    data object SleepTimer : PlayerSheet
    data object Queue : PlayerSheet
    data object SkipRule : PlayerSheet
    data class BookmarkEditor(
        val editingBookmark: TimeBookmark? = null,
        val initialPositionMs: Long = 0L,
        val initialEndPositionMs: Long? = null,
    ) : PlayerSheet
    data class TagActions(val tag: PlayerTagDisplay) : PlayerSheet
    data class AuthorActions(val author: AuthorRef) : PlayerSheet
    data object Download : PlayerSheet
    data object ExternalPlayers : PlayerSheet
    data object ShelfPicker : PlayerSheet
    data object Cast : PlayerSheet
}

/**
 * One-shot UI side effects emitted by [PlayerViewModel].
 */
sealed interface PlayerSideEffect {
    data class ShowMessage(val message: String) : PlayerSideEffect
    data class RequestAutoFullscreen(val landscape: Boolean) : PlayerSideEffect
    sealed interface QueueNavigation : PlayerSideEffect
    data class OpenAudioFromQueue(val item: MediaItem, val queueToken: String) : QueueNavigation
    data class OpenGalleryFromQueue(
        val item: MediaItem,
        val offlineOnly: Boolean,
        val queueToken: String,
    ) : QueueNavigation
    data object CloseAfterRemoval : PlayerSideEffect
    data object SuppressAutoPipOnce : PlayerSideEffect
}

/**
 * High-frequency playback progress snapshot separated from structural UI state so 200ms position
 * ticks never recompose the detail pane, sheets, or player surface.
 */
@Immutable
data class PlayerProgressSnapshot(
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
)
