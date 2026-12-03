package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.motion.BloubSilhouette
import com.raven.app.core.designsystem.motion.BloubSilhouettes
import com.raven.app.core.designsystem.motion.PROFILE_SAMPLES
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.runAmbientFrameLoop
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val MAX_HALO_ALPHA = 0.22f
internal const val STATIC_TIME_SEC = 0.35f

/**
 * Raven's living Dark Obsidian × Raven Crimson morphing presence orb modeled after `bloub`
 * with expressive bean-eyes (`豆豆眼`), depth-sorted 3D orbital rings, and spiral vortex particles.
 *
 * Strictly honors [LocalMotionReduced]: when reduced motion is active, runs zero infinite frame
 * loops and snaps directly to crisp static silhouettes.
 */
@Composable
fun RavenBloubPresence(
    mood: BloubMood,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    accentColor: Color = LocalRavenColors.current.crimson,
    interactive: Boolean = true,
    contentDescription: String? = null,
) {
    val colors = LocalRavenColors.current
    val resolvedAccent = if (accentColor == Color.Unspecified) colors.crimson else accentColor
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()
    val motion = remember { BloubMotion(mood) }
    BloubAnimationEffects(motion, mood, motionReduced)
    val interactionSource = remember { MutableInteractionSource() }
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    val interactiveModifier = if (interactive) {
        Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Button) {
                motion.tapCount++
                feedback.perform(RavenFeedbackEffect.TAP)
                if (!motionReduced) motion.animateTap(scope)
            }
    } else {
        Modifier
    }

    Box(
        modifier = modifier.then(semanticsModifier).then(interactiveModifier)
            .ravenBurstFeedback(trigger = motion.tapCount, burstColor = resolvedAccent, enabled = interactive),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .ravenMotionFrameRate(active = motion.isAnimating, withLayer = false)
                .graphicsLayer()
                .drawBloubPresence(motion, colors, resolvedAccent, motionReduced),
        )
    }
}

internal class BloubMotion(initialMood: BloubMood) {
    val frameTimeSec = mutableFloatStateOf(STATIC_TIME_SEC)
    var currentMood by mutableStateOf(initialMood)
    val fromSilhouette = BloubSilhouette().copyFrom(BloubSilhouettes.forMood(initialMood))
    val blendedSilhouette = BloubSilhouette().copyFrom(BloubSilhouettes.forMood(initialMood))
    val morphProgress = Animatable(1f)
    val tapSquash = Animatable(0f)
    val winkProgress = Animatable(0f)
    val pointsBuffer = FloatArray(PROFILE_SAMPLES * 2)
    val bodyPath = Path()
    val crestPath = Path()
    val mouthPath = Path()
    val arcPath = Path()
    var tapCount by mutableIntStateOf(0)

    val isAnimating: Boolean
        get() = morphProgress.isRunning || tapSquash.isRunning || winkProgress.isRunning

    fun animateTap(scope: CoroutineScope) {
        scope.launch {
            tapSquash.animateTo(1f, tween(durationMillis = 70, easing = FastOutSlowInEasing))
            tapSquash.animateTo(0f, spring(dampingRatio = 0.58f, stiffness = 420f))
        }
        scope.launch {
            winkProgress.animateTo(1f, tween(durationMillis = 70, easing = FastOutSlowInEasing))
            winkProgress.animateTo(0f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
        }
    }
}

@Composable
private fun BloubAnimationEffects(motion: BloubMotion, mood: BloubMood, motionReduced: Boolean) = with(motion) {
    LaunchedEffect(mood, motionReduced) {
        if (mood != currentMood) {
            fromSilhouette.copyFrom(blendedSilhouette)
            currentMood = mood
            if (motionReduced) {
                blendedSilhouette.copyFrom(BloubSilhouettes.forMood(mood))
                morphProgress.snapTo(1f)
            } else {
                morphProgress.snapTo(0f)
                morphProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = RavenMotion.gentleSpatialSpringSpec(),
                )
            }
        } else if (motionReduced) {
            blendedSilhouette.copyFrom(BloubSilhouettes.forMood(mood))
            morphProgress.snapTo(1f)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(motionReduced, lifecycleOwner) {
        if (motionReduced) {
            tapSquash.snapTo(0f)
            winkProgress.snapTo(0f)
            frameTimeSec.floatValue = STATIC_TIME_SEC
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Idle breathing is decorative: ~60fps. Morph/tap Animatables still invalidate every vsync.
            runAmbientFrameLoop { dt -> frameTimeSec.floatValue += dt }
        }
    }
}
