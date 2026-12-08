package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal fun rememberTutorialEnterTransition(motionReduced: Boolean) = remember(motionReduced) {
    if (motionReduced) {
        fadeIn(snap())
    } else {
        scaleIn(
            initialScale = 0.94f,
            animationSpec = spring(
                dampingRatio = 0.78f,
                stiffness = 460f,
                visibilityThreshold = 0.001f,
            ),
        ) + fadeIn(tween(160))
    }
}

@Composable
internal fun rememberTutorialExitTransition(motionReduced: Boolean) = remember(motionReduced) {
    if (motionReduced) {
        fadeOut(snap())
    } else {
        scaleOut(
            targetScale = 0.94f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 520f,
                visibilityThreshold = 0.001f,
            ),
        ) + fadeOut(tween(120))
    }
}
