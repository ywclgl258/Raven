package com.raven.app.core.designsystem.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer

/** v4.0 physical reveal start scale (never below 0.92, never scale(0f)). */
const val RAVEN_MENU_REVEAL_START_SCALE: Float = 0.94f

/** Transform origin for menus/popovers anchored at the trigger control (top-start). */
fun ravenMenuTransformOrigin(): TransformOrigin = TransformOrigin(0f, 0f)

/** Animates a popover/menu from `0.94f + alpha 0` to rest over 180ms (eased out). */
@Composable
fun Modifier.ravenMenuReveal(
    origin: TransformOrigin = ravenMenuTransformOrigin(),
    motionReduced: Boolean = LocalMotionReduced.current,
): Modifier {
    if (motionReduced) return this
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { revealed = true }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(RavenDuration.State, easing = RavenMotion.FluidEaseOut),
        label = "ravenMenuReveal",
    )
    val scale = RAVEN_MENU_REVEAL_START_SCALE + (1f - RAVEN_MENU_REVEAL_START_SCALE) * progress
    return this.graphicsLayer {
        transformOrigin = origin
        scaleX = scale
        scaleY = scale
        alpha = progress
    }
}
