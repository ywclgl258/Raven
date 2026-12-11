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
    state: PlayerGestureState,
    taps: PlayerGestureTapActions,
    drags: PlayerGestureDragActions,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val feedback = LocalRavenFeedback.current
    val edgeDeadZonePx = with(density) { EDGE_DEAD_ZONE_DP.dp.toPx() }
    val lockUpDragPx = with(density) { LONG_PRESS_LOCK_UP_DRAG_DP.dp.toPx() }
    val speedStepDragPx = with(density) { LONG_PRESS_SPEED_STEP_DRAG_DP.dp.toPx() }

    val input = rememberUpdatedState(
        PlayerGestureInput(
            state = state,
            taps = taps,
            drags = drags,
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
