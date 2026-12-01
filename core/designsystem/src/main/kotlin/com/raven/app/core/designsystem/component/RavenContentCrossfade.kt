package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

/** Short opacity swap for coarse view stages. Keep item updates inside the current stage. */
@Composable
fun <T> RavenContentCrossfade(
    targetState: T,
    modifier: Modifier = Modifier,
    label: String = "ravenContentCrossfade",
    content: @Composable (T) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    AnimatedContent(
        targetState = targetState,
        transitionSpec = {
            val fade = if (motionReduced) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val enter = fadeIn(tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing))
                val exit = fadeOut(tween(RavenMotion.LABEL_EXIT_MS, easing = RavenMotion.HarmonyStandardEasing))
                enter togetherWith exit
            }
            fade.using(
                SizeTransform(clip = true) { _, _ ->
                    if (motionReduced) snap()
                    else tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing)
                },
            )
        },
        modifier = modifier,
        label = label,
        content = { state -> content(state) },
    )
}
