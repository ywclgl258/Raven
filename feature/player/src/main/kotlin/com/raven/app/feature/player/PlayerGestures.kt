package com.raven.app.feature.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenFeedback

/**
 * Full-surface Compose pointer gesture layer supporting:
 * - Single tap: toggle controls (or briefly reveal unlock pill when locked)
 * - Double tap: left 40% rewind / center 20% fullscreen / right 40% forward
 * - Long press: temporary playback speed while held, restoring cleanly on release or cancel
 * - Horizontal drag: scrubbed timeline seek with an optional thumbnail preview
 * - Vertical drag: left half brightness / right half media volume
 */
@Composable
internal fun PlayerGestureLayer(
    isLocked: Boolean,
    durationMs: Long,
    currentPositionMs: Long,
    sensitivitySeconds: Int,
    currentBrightnessProvider: () -> Float,
    currentVolumeRatioProvider: () -> Float,
    onSingleTap: () -> Unit,
    onLockedTap: () -> Unit,
    onDoubleTapZone: (PlayerTapZone) -> Unit,
    onLongPressStart: () -> Unit,
    onLongPressEnd: () -> Unit,
    onSeekDragPreview: (targetMs: Long, deltaMs: Long) -> Unit,
    onSeekDragCommit: (targetMs: Long) -> Unit,
    onSeekDragCancel: () -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVerticalDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    currentPositionMsProvider: () -> Long = { currentPositionMs },
    longPressBaseSpeed: Float = 2.0f,
    onLongPressSpeedChange: (Float) -> Unit = {},
    onLongPressLock: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val feedback = LocalRavenFeedback.current
    val edgeDeadZonePx = with(density) { EDGE_DEAD_ZONE_DP.dp.toPx() }
    val lockUpDragPx = with(density) { LONG_PRESS_LOCK_UP_DRAG_DP.dp.toPx() }
    val speedStepDragPx = with(density) { LONG_PRESS_SPEED_STEP_DRAG_DP.dp.toPx() }

    val input = rememberUpdatedState(
        PlayerGestureInput(
            state = PlayerGestureState(
                isLocked, durationMs, currentPositionMsProvider, sensitivitySeconds,
                currentBrightnessProvider, currentVolumeRatioProvider, longPressBaseSpeed,
            ),
            taps = PlayerGestureTapActions(
                onSingleTap, onLockedTap, onDoubleTapZone, onLongPressStart, onLongPressEnd,
                onLongPressSpeedChange, onLongPressLock,
            ),
            drags = PlayerGestureDragActions(
                onSeekDragPreview, onSeekDragCommit, onSeekDragCancel, onBrightnessChange,
                onVolumeChange, onVerticalDragEnd,
            ),
        ),
    )

    val tapMemory = remember { PlayerTapMemory() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(PlayerTestTags.PLAYER_GESTURE_LAYER)
            .pointerInput(edgeDeadZonePx, lockUpDragPx, speedStepDragPx) {
                awaitEachGesture {
                    handlePlayerPointer(
                        input, edgeDeadZonePx, lockUpDragPx, speedStepDragPx, feedback, tapMemory,
                        scope,
                    )
                }
            },
    )
}
