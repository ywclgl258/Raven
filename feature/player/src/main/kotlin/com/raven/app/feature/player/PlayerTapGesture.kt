package com.raven.app.feature.player

import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun dispatchPlayerTap(
    input: State<PlayerGestureInput>,
    downPos: Offset,
    touchSlop: Float,
    doubleTapTimeout: Long,
    widthPx: Float,
    tapMemory: PlayerTapMemory,
    scope: CoroutineScope,
) {
    val now = SystemClock.uptimeMillis()
    val zone = classifyTapZone(downPos.x / widthPx)
    val isContinuationSkip = zone != PlayerTapZone.CENTER_FULLSCREEN &&
        tapMemory.lastSkipZone == zone &&
        (now - tapMemory.lastSkipTimeMs) <= DOUBLE_TAP_CHAIN_WINDOW_MS
    val isDoubleTap = tapMemory.lastTapTimeMs > 0L &&
        (now - tapMemory.lastTapTimeMs) <= doubleTapTimeout &&
        hypot(
            downPos.x - tapMemory.lastTapPos.x,
            downPos.y - tapMemory.lastTapPos.y,
        ) <= touchSlop * 6f

    if (isContinuationSkip || isDoubleTap) {
        tapMemory.pendingSingleTapJob?.cancel()
        tapMemory.pendingSingleTapJob = null
        tapMemory.lastTapTimeMs = 0L
        if (zone != PlayerTapZone.CENTER_FULLSCREEN) {
            tapMemory.lastSkipZone = zone
            tapMemory.lastSkipTimeMs = now
        } else {
            tapMemory.lastSkipZone = null
            tapMemory.lastSkipTimeMs = 0L
        }
        input.value.taps.onDoubleTapZone(zone)
    } else {
        tapMemory.lastSkipZone = null
        tapMemory.lastSkipTimeMs = 0L
        tapMemory.lastTapTimeMs = now
        tapMemory.lastTapPos = downPos
        tapMemory.pendingSingleTapJob?.cancel()
        tapMemory.pendingSingleTapJob = scope.launch {
            delay(doubleTapTimeout)
            tapMemory.lastTapTimeMs = 0L
            input.value.taps.onSingleTap()
        }
    }
}
