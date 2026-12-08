package com.raven.app.core.designsystem.component

import android.os.Build
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.launch

/** Edge from which a system predictive back gesture originated. */
enum class RavenBackSwipeEdge {
    LEFT,
    RIGHT,
    NONE,
}

/**
 * Live visual transform applied to an overlay/dialog surface while the user scrubs a predictive
 * back gesture on Android 14+ (API 34+).
 */
@Immutable
data class RavenPredictiveBackTransform(
    val scale: Float,
    val alpha: Float,
    val translationXFraction: Float,
)

private const val PREDICTIVE_BACK_MAX_SCALE_DELTA = 0.10f
private const val PREDICTIVE_BACK_MAX_ALPHA_DELTA = 0.18f
private const val PREDICTIVE_BACK_MAX_SHIFT_FRACTION = 0.045f

/**
 * Computes deterministic scale, alpha, and edge-aware horizontal nudge for a predictive back
 * gesture in `0f..1f`. Returns an identity transform under [motionReduced] or non-finite inputs.
 */
fun computePredictiveBackTransform(
    progress: Float,
    swipeEdge: RavenBackSwipeEdge,
    motionReduced: Boolean = false,
): RavenPredictiveBackTransform {
    if (motionReduced || !progress.isFinite()) {
        return RavenPredictiveBackTransform(scale = 1f, alpha = 1f, translationXFraction = 0f)
    }
    val clamped = progress.coerceIn(0f, 1f)
    val eased = clamped * (2f - clamped)
    val direction = when (swipeEdge) {
        RavenBackSwipeEdge.LEFT -> 1f
        RavenBackSwipeEdge.RIGHT -> -1f
        RavenBackSwipeEdge.NONE -> 0f
    }
    return RavenPredictiveBackTransform(
        scale = 1f - eased * PREDICTIVE_BACK_MAX_SCALE_DELTA,
        alpha = 1f - eased * PREDICTIVE_BACK_MAX_ALPHA_DELTA,
        translationXFraction = direction * eased * PREDICTIVE_BACK_MAX_SHIFT_FRACTION,
    )
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
internal fun TutorialPredictiveBackObserverApi34(
    predictiveProgress: Animatable<Float, AnimationVector1D>,
    motionReduced: Boolean,
    onSwipeEdgeChange: (RavenBackSwipeEdge) -> Unit,
    onBackCommitted: () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentMotionReduced by rememberUpdatedState(motionReduced)
    val currentOnSwipeEdgeChange by rememberUpdatedState(onSwipeEdgeChange)
    val currentOnBackCommitted by rememberUpdatedState(onBackCommitted)

    DisposableEffect(view) {
        val dispatcher = view.findOnBackInvokedDispatcher() ?: return@DisposableEffect onDispose {}
        val callback = object : OnBackAnimationCallback {
            override fun onBackStarted(backEvent: BackEvent) {
                currentOnSwipeEdgeChange(backEvent.toRavenBackSwipeEdge())
                scope.launch {
                    predictiveProgress.snapTo(backEvent.progress.coerceIn(0f, 1f))
                }
            }

            override fun onBackProgressed(backEvent: BackEvent) {
                currentOnSwipeEdgeChange(backEvent.toRavenBackSwipeEdge())
                scope.launch {
                    predictiveProgress.snapTo(backEvent.progress.coerceIn(0f, 1f))
                }
            }

            override fun onBackCancelled() {
                scope.launch {
                    if (currentMotionReduced) {
                        predictiveProgress.snapTo(0f)
                    } else {
                        predictiveProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = RavenMotion.interactiveSpringSpec(),
                        )
                    }
                    currentOnSwipeEdgeChange(RavenBackSwipeEdge.NONE)
                }
            }

            override fun onBackInvoked() {
                currentOnBackCommitted()
            }
        }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        onDispose {
            dispatcher.unregisterOnBackInvokedCallback(callback)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private fun BackEvent.toRavenBackSwipeEdge(): RavenBackSwipeEdge = when (swipeEdge) {
    BackEvent.EDGE_LEFT -> RavenBackSwipeEdge.LEFT
    BackEvent.EDGE_RIGHT -> RavenBackSwipeEdge.RIGHT
    else -> RavenBackSwipeEdge.NONE
}
