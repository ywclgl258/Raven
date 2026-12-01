package com.raven.app.feature.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class ReaderZoomState(size: MutableState<IntSize>) {
    var zoom by mutableFloatStateOf(ReaderGeometry.MIN_ZOOM)
    var pan by mutableStateOf(PanOffset.ZERO)
    var doubleTapAnimJob: Job? = null
    var viewportSize by size

    fun animateTo(nextZoom: Float, targetPan: PanOffset, motionReduced: Boolean, scope: CoroutineScope) {
        val startZoom = zoom
        val startPan = pan
        doubleTapAnimJob?.cancel()
        if (motionReduced) {
            zoom = nextZoom
            pan = targetPan
        } else {
            doubleTapAnimJob = scope.launch {
                val progress = Animatable(0f)
                progress.animateTo(1f, RavenMotion.interactiveSpringSpec()) {
                    zoom = startZoom + (nextZoom - startZoom) * value
                    pan = PanOffset(
                        startPan.x + (targetPan.x - startPan.x) * value,
                        startPan.y + (targetPan.y - startPan.y) * value,
                    )
                }
            }
        }
    }
}

@Composable
internal fun rememberReaderZoomState(key: Any): ReaderZoomState {
    val size = remember { mutableStateOf(IntSize.Zero) }
    return remember(key) { ReaderZoomState(size) }
}
