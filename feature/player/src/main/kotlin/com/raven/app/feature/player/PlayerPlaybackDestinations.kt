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
        currentPositionMsProvider = actions.sheets.currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSetLoopA = { actions.loop.setLoopA(actions.sheets.currentPlaybackPositionMs()) },
        onSetLoopB = { actions.loop.setLoopB(actions.sheets.currentPlaybackPositionMs()) },
        onJumpToLoopA = actions.loop.jumpToLoopStart,
        onTogglePlayPause = actions.transport.togglePlayPause,
        onSeekBy = actions.transport.seekBy,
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
        onClearLoop = actions.loop.clearLoop,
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
        currentPositionMsProvider = actions.sheets.currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSave = { introStartSec, introEndSec, outroSec, autoSkip ->
            actions.loop.saveSkipRule(introStartSec, introEndSec, outroSec, autoSkip)
            overlay.dismiss()
        },
        onClear = {
            actions.loop.clearSkipRule()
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
            actions.sheets.setSleepTimerMinutes(minutes)
            overlay.dismiss()
        },
        onCancelTimer = {
            actions.sheets.cancelSleepTimer()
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
                actions.library.addTimeBookmark(label, group, bookmark.initialPositionMs, bookmark.initialEndPositionMs)
            } else {
                actions.library.updateTimeBookmark(editing, label, group)
            }
            overlay.dismiss()
        },
    )
}
