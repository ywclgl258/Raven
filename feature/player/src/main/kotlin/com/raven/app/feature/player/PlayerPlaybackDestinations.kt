package com.raven.app.feature.player

import androidx.compose.runtime.Composable

@Composable
internal fun PlayerAbLoopDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerAbLoopSheet(
        uiState = uiState,
        currentPositionMsProvider = actions.currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSetLoopA = { actions.setLoopA(actions.currentPlaybackPositionMs()) },
        onSetLoopB = { actions.setLoopB(actions.currentPlaybackPositionMs()) },
        onJumpToLoopA = actions.jumpToLoopStart,
        onTogglePlayPause = actions.togglePlayPause,
        onSeekBy = actions.seekBy,
        onSaveSegment = {
            val loop = uiState.loopRange
            if (loop.isActive) {
                overlay.show(
                    PlayerSheet.BookmarkEditor(
                        initialPositionMs = loop.startMs,
                        initialEndPositionMs = loop.endMs,
                    ),
                )
            }
        },
        onClearLoop = actions.clearLoop,
    )
}

@Composable
internal fun PlayerSkipRuleDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerSkipRuleSheet(
        uiState = uiState,
        currentPositionMsProvider = actions.currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSave = { introStartSec, introEndSec, outroSec, autoSkip ->
            actions.saveSkipRule(introStartSec, introEndSec, outroSec, autoSkip)
            overlay.dismiss()
        },
        onClear = {
            actions.clearSkipRule()
            overlay.dismiss()
        },
    )
}

@Composable
internal fun PlayerSleepTimerDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerSleepTimerSheet(
        uiState = uiState,
        onDismiss = overlay::dismiss,
        onSetMinutes = { minutes ->
            actions.setSleepTimerMinutes(minutes)
            overlay.dismiss()
        },
        onCancelTimer = {
            actions.cancelSleepTimer()
            overlay.dismiss()
        },
    )
}

@Composable
internal fun PlayerBookmarkEditorDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    bookmark: PlayerSheet.BookmarkEditor,
) {
    PlayerBookmarkEditorSheet(
        editing = bookmark.editingBookmark,
        positionMs = bookmark.editingBookmark?.positionMs ?: bookmark.initialPositionMs,
        endPositionMs = bookmark.editingBookmark?.endPositionMs ?: bookmark.initialEndPositionMs,
        existingGroups = uiState.existingBookmarkGroups,
        onDismiss = overlay::dismiss,
        onSave = { label, group ->
            val editing = bookmark.editingBookmark
            if (editing == null) {
                actions.addTimeBookmark(label, group, bookmark.initialPositionMs, bookmark.initialEndPositionMs)
            } else {
                actions.updateTimeBookmark(editing, label, group)
            }
            overlay.dismiss()
        },
    )
}
