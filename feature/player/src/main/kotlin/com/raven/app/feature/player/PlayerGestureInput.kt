package com.raven.app.feature.player

import androidx.compose.ui.geometry.Offset
import com.raven.app.core.designsystem.motion.RavenVelocityTracker
import kotlinx.coroutines.Job

/** 手势判定所需的实时播放状态。 */
internal class PlayerGestureState(
    val isLocked: Boolean,
    val durationMs: Long,
    val currentPositionMs: Long,
    val currentPositionMsProvider: () -> Long = { currentPositionMs },
    val sensitivitySeconds: Int,
    val currentBrightnessProvider: () -> Float,
    val currentVolumeRatioProvider: () -> Float,
    val longPressBaseSpeed: Float,
)

/** 点按、双击与长按回调。 */
internal class PlayerGestureTapActions(
    val onSingleTap: () -> Unit,
    val onLockedTap: () -> Unit,
    val onDoubleTapZone: (PlayerTapZone) -> Unit,
    val onLongPressStart: () -> Unit,
    val onLongPressEnd: () -> Unit,
    val onLongPressSpeedChange: (Float) -> Unit,
    val onLongPressLock: () -> Unit,
)

/** 拖拽进度、亮度与音量回调。 */
internal class PlayerGestureDragActions(
    val onSeekDragPreview: (targetMs: Long, deltaMs: Long) -> Unit,
    val onSeekDragCommit: (targetMs: Long) -> Unit,
    val onSeekDragCancel: () -> Unit,
    val onBrightnessChange: (Float) -> Unit,
    val onVolumeChange: (Float) -> Unit,
    val onVerticalDragEnd: () -> Unit,
)

internal class PlayerGestureInput(
    val state: PlayerGestureState,
    val taps: PlayerGestureTapActions,
    val drags: PlayerGestureDragActions,
)

internal class PlayerTapMemory {
    var lastTapTimeMs: Long = 0L
    var lastTapPos: Offset = Offset.Zero
    var lastSkipZone: PlayerTapZone? = null
    var lastSkipTimeMs: Long = 0L
    var pendingSingleTapJob: Job? = null
}

internal class PlayerDragSession(startMs: Long, downPos: Offset) {
    var dragMode = ActiveDragMode.NONE
    var cumulativeDeltaX = 0f
    var cumulativeDeltaY = 0f
    var seekStartMs = startMs
    var lastSeekTargetMs = seekStartMs
    var verticalStartRatio = 0.5f
    var seekBoundaryEdge = 0
    var verticalBoundaryEdge = 0
    var longPressTriggered = false
    var pointerReleased = false
    var gestureCancelled = false
    var longPressAnchor = downPos
    val seekVelocityTracker = RavenVelocityTracker()
}

internal enum class ActiveDragMode {
    NONE,
    HORIZONTAL_SEEK,
    LEFT_BRIGHTNESS,
    RIGHT_VOLUME,
}
