package com.raven.app.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun resetPlayerZoom(zoom: PlayerViewportState, motionReduced: Boolean, scope: CoroutineScope) {
    zoom.zoomSnapJob?.cancel()
    val startScale = zoom.zoomScale
    val startPan = zoom.panOffset
    if (motionReduced || startScale <= 1.005f) {
        zoom.zoomScale = 1f
        zoom.panOffset = Offset.Zero
    } else {
        zoom.zoomSnapJob = scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = RavenMotion.interactiveSpringSpec(),
            ) {
                val t = value
                zoom.zoomScale = startScale + (1f - startScale) * t
                zoom.panOffset = Offset(
                    x = startPan.x * (1f - t),
                    y = startPan.y * (1f - t),
                )
            }
            zoom.zoomScale = 1f
            zoom.panOffset = Offset.Zero
        }
    }
}

@Composable
internal fun Modifier.playerZoomGestures(uiState: PlayerUiState, zoom: PlayerViewportState, resetZoomAction: () -> Unit): Modifier {
    val isLocked = uiState.local.isLocked
    val currentResetZoom by rememberUpdatedState(resetZoomAction)
    return this
        .onSizeChanged { zoom.viewportSize = it }
        .pointerInput(isLocked, zoom) {
            if (isLocked) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                zoom.zoomSnapJob?.cancel()
                var zoomDetected = false
                var singleFingerPanning = false
                val downPos = down.position
                val touchSlop = viewConfiguration.touchSlop
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressedChanges = event.changes.filter { it.pressed }
                    val pressedCount = pressedChanges.size
                    if (pressedCount >= 2) {
                        zoomDetected = true
                        singleFingerPanning = false
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val nextScale = (zoom.zoomScale * zoomChange).coerceIn(1f, 3f)
                        val maxOffsetX = (zoom.viewportSize.width * (nextScale - 1f)) * 0.5f
                        val maxOffsetY = (zoom.viewportSize.height * (nextScale - 1f)) * 0.5f
                        zoom.zoomScale = nextScale
                        zoom.panOffset = if (zoom.zoomScale <= 1.005f) {
                            Offset.Zero
                        } else {
                            Offset(
                                x = (zoom.panOffset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                                y = (zoom.panOffset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY),
                            )
                        }
                        event.changes.forEach { it.consume() }
                    } else if (pressedCount == 1 && !zoomDetected && zoom.zoomScale > 1.01f) {
                        // Phase 3: When zoomed in (> 1.01x), take over single-finger drag for panning
                        // so it never conflicts with seek/brightness/volume gestures below.
                        val single = pressedChanges.first()
                        if (!singleFingerPanning) {
                            val dx = single.position.x - downPos.x
                            val dy = single.position.y - downPos.y
                            if (hypot(dx, dy) > touchSlop) {
                                singleFingerPanning = true
                            }
                        }
                        if (singleFingerPanning) {
                            val panChange = event.calculatePan()
                            val maxOffsetX = (zoom.viewportSize.width * (zoom.zoomScale - 1f)) * 0.5f
                            val maxOffsetY = (zoom.viewportSize.height * (zoom.zoomScale - 1f)) * 0.5f
                            zoom.panOffset = Offset(
                                x = (zoom.panOffset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                                y = (zoom.panOffset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY),
                            )
                            single.consume()
                        }
                    } else if (zoomDetected && pressedCount == 0) {
                        if (zoom.zoomScale < 1.05f) {
                            currentResetZoom()
                        }
                        break
                    } else if (pressedCount == 0) {
                        break
                    }
                }
            }
        }
}
