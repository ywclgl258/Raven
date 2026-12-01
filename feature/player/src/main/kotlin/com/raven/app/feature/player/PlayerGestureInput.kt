package com.raven.app.feature.player

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Job

internal class PlayerGestureInput(
    val isLocked: Boolean,
    val durationMs: Long,
    val currentPositionMsProvider: () -> Long,
    val sensitivitySeconds: Int,
    val currentBrightnessProvider: () -> Float,
    val currentVolumeRatioProvider: () -> Float,
    val longPressBaseSpeed: Float,
    val onSingleTap: () -> Unit,
    val onLockedTap: () -> Unit,
    val onDoubleTapZone: (PlayerTapZone) -> Unit,
    val onLongPressStart: () -> Unit,
    val onLongPressEnd: () -> Unit,
    val onLongPressSpeedChange: (Float) -> Unit,
    val onLongPressLock: () -> Unit,
    val onSeekDragPreview: (targetMs: Long, deltaMs: Long) -> Unit,
    val onSeekDragCommit: (targetMs: Long) -> Unit,
    val onSeekDragCancel: () -> Unit,
    val onBrightnessChange: (Float) -> Unit,
    val onVolumeChange: (Float) -> Unit,
    val onVerticalDragEnd: () -> Unit,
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
    var longPressTriggered = false
    var pointerReleased = false
    var gestureCancelled = false
    var longPressAnchor = downPos
}

internal enum class ActiveDragMode {
    NONE,
    HORIZONTAL_SEEK,
    LEFT_BRIGHTNESS,
    RIGHT_VOLUME,
}
