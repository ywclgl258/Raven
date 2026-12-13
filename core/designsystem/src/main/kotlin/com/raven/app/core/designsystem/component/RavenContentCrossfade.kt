package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

/** Retire the previous stage before the new data can reach its grid or actions. */
@Composable
fun <T> RavenContentCrossfade(
    targetState: T,
    modifier: Modifier = Modifier,
    label: String = "ravenContentCrossfade",
    content: @Composable (T) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    key(label, targetState) {
        val reveal = remember { Animatable(if (motionReduced) 1f else 0.72f) }
        LaunchedEffect(motionReduced) {
            if (motionReduced) reveal.snapTo(1f)
            else reveal.animateTo(1f, tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing))
        }
        Box(modifier.graphicsLayer { alpha = if (motionReduced) 1f else reveal.value }) {
            content(targetState)
        }
    }
}
