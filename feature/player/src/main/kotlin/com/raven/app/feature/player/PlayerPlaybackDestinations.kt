package com.raven.app.feature.player

import androidx.compose.runtime.Composable

@Composable
internal fun PlayerAbLoopDestination(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerAbLoopSheet(
        uiState = uiState,
        currentPositionMsProvider = viewModel::currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSetLoopA = viewModel::setLoopA,
        onSetLoopB = viewModel::setLoopB,
        onJumpToLoopA = viewModel::jumpToLoopStart,
        onTogglePlayPause = viewModel::togglePlayPause,
        onSeekBy = viewModel::seekBy,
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
        onClearLoop = viewModel::clearLoop,
    )
}

@Composable
internal fun PlayerSkipRuleDestination(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerSkipRuleSheet(
        uiState = uiState,
        currentPositionMsProvider = viewModel::currentPlaybackPositionMs,
        onDismiss = overlay::dismiss,
        onSave = { introStartSec, introEndSec, outroSec, autoSkip ->
            viewModel.saveSkipRule(introStartSec, introEndSec, outroSec, autoSkip)
            overlay.dismiss()
        },
        onClear = {
            viewModel.clearSkipRule()
            overlay.dismiss()
        },
    )
}

@Composable
internal fun PlayerSleepTimerDestination(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    PlayerSleepTimerSheet(
        uiState = uiState,
        onDismiss = overlay::dismiss,
        onSetMinutes = { minutes ->
            viewModel.setSleepTimerMinutes(minutes)
            overlay.dismiss()
        },
        onCancelTimer = {
            viewModel.cancelSleepTimer()
            overlay.dismiss()
        },
    )
}

@Composable
internal fun PlayerBookmarkEditorDestination(
    viewModel: PlayerViewModel,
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
                viewModel.addTimeBookmark(label, group, bookmark.initialPositionMs, bookmark.initialEndPositionMs)
            } else {
                viewModel.updateTimeBookmark(bookmark = editing, label = label, groupName = group)
            }
            overlay.dismiss()
        },
    )
}
