package com.raven.app.feature.player

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job

@Stable
internal class PlayerOverlayState {
    var controlsVisible by mutableStateOf(true)
    var isScrubbing by mutableStateOf(false)
    /** Average luminance (0f..1f) of the sampled video frame; drives the bright-frame dimming layer. */
    var frameLuminance by mutableFloatStateOf(0f)
    var activeSheet by mutableStateOf<PlayerSheet?>(null)
    var gestureHudState by mutableStateOf<PlayerGestureHudState>(PlayerGestureHudState.Hidden)
    fun dismiss() { activeSheet = null }
    fun show(sheet: PlayerSheet) { activeSheet = sheet }

    var doubleTapHudJob: Job? = null
    val doubleTapAccumulator = DoubleTapSkipAccumulator()
    var unlockPillVisible by mutableStateOf(true)
    var unlockPillTick by mutableIntStateOf(0)
    var controlsInteractionTick by mutableIntStateOf(0)

    fun markControlsInteraction() {
        controlsInteractionTick += 1
    }
}

@Stable
internal class PlayerViewportState(mirror: MutableState<Boolean>) {
    var mirrored by mirror
    var zoomScale by mutableFloatStateOf(1f)
    var panOffset by mutableStateOf(Offset.Zero)
    var viewportSize by mutableStateOf(IntSize.Zero)
    var zoomSnapJob: Job? = null
}
