package com.raven.app.core.designsystem.component

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced

/**
 * Single instructional step inside a first-use feature tutorial.
 */
@Immutable
data class RavenTutorialStep(
    val title: String,
    val description: String,
    val icon: ImageVector = RavenIcons.Outlined.AutoAwesome,
    val badge: String? = null,
)

/**
 * First-use feature onboarding dialog built on [RavenDialog] with spring-animated step dots,
 * directional spring step transitions, live Android 14+ predictive back preview, scrollable body
 * for 200% font scale resilience, and a one-tap dismiss flow.
 */
@Composable
fun RavenFeatureTutorialDialog(
    featureTitle: String,
    steps: List<RavenTutorialStep>,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    onSkipAll: (() -> Unit)? = null,
) {
    if (steps.isEmpty()) return
    val motionReduced = LocalMotionReduced.current
    var currentIndex by remember(featureTitle, steps) { mutableIntStateOf(0) }
    val clampedIndex = currentIndex.coerceIn(0, steps.lastIndex)
    val isLastStep = clampedIndex >= steps.lastIndex
    val scrollState = rememberScrollState()
    val contentVisibleState = remember(motionReduced) {
        MutableTransitionState(motionReduced).apply { targetState = true }
    }
    val predictiveProgress = remember { Animatable(0f) }
    var predictiveSwipeEdge by remember { mutableStateOf(RavenBackSwipeEdge.NONE) }

    RavenDialog(
        onDismissRequest = onComplete,
        modifier = modifier.testTag("raven_feature_tutorial_dialog"),
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            TutorialPredictiveBackObserverApi34(
                predictiveProgress = predictiveProgress,
                motionReduced = motionReduced,
                onSwipeEdgeChange = { predictiveSwipeEdge = it },
                onBackCommitted = onComplete,
            )
        }

        TutorialDialogAnimatedContent(
            featureTitle = featureTitle,
            steps = steps,
            clampedIndex = clampedIndex,
            isLastStep = isLastStep,
            scrollState = scrollState,
            motionReduced = motionReduced,
            contentVisibleState = contentVisibleState,
            predictiveProgress = predictiveProgress,
            predictiveSwipeEdge = predictiveSwipeEdge,
            onClose = onComplete,
            onPrevious = { currentIndex = (clampedIndex - 1).coerceAtLeast(0) },
            onNextOrComplete = {
                if (isLastStep) {
                    onComplete()
                } else {
                    currentIndex = (clampedIndex + 1).coerceAtMost(steps.lastIndex)
                }
            },
            onSkipAll = onSkipAll,
        )
    }
}

@Composable
private fun TutorialDialogAnimatedContent(
    featureTitle: String,
    steps: List<RavenTutorialStep>,
    clampedIndex: Int,
    isLastStep: Boolean,
    scrollState: ScrollState,
    motionReduced: Boolean,
    contentVisibleState: MutableTransitionState<Boolean>,
    predictiveProgress: Animatable<Float, AnimationVector1D>,
    predictiveSwipeEdge: RavenBackSwipeEdge,
    onClose: () -> Unit,
    onPrevious: () -> Unit,
    onNextOrComplete: () -> Unit,
    onSkipAll: (() -> Unit)?,
) {
    val enterTransition = rememberTutorialEnterTransition(motionReduced)
    val exitTransition = rememberTutorialExitTransition(motionReduced)
    val isMotionActive = !motionReduced && (
        !contentVisibleState.isIdle ||
            predictiveProgress.isRunning ||
            predictiveProgress.value > 0.001f
        )
    AnimatedVisibility(
        visibleState = contentVisibleState,
        enter = enterTransition,
        exit = exitTransition,
    ) {
        TutorialDialogColumnContent(
            featureTitle = featureTitle,
            steps = steps,
            clampedIndex = clampedIndex,
            isLastStep = isLastStep,
            scrollState = scrollState,
            motionReduced = motionReduced,
            predictiveProgress = predictiveProgress,
            predictiveSwipeEdge = predictiveSwipeEdge,
            isMotionActive = isMotionActive,
            onClose = onClose,
            onPrevious = onPrevious,
            onNextOrComplete = onNextOrComplete,
            onSkipAll = onSkipAll,
        )
    }
}

@Composable
private fun TutorialDialogColumnContent(
    featureTitle: String,
    steps: List<RavenTutorialStep>,
    clampedIndex: Int,
    isLastStep: Boolean,
    scrollState: ScrollState,
    motionReduced: Boolean,
    predictiveProgress: Animatable<Float, AnimationVector1D>,
    predictiveSwipeEdge: RavenBackSwipeEdge,
    isMotionActive: Boolean,
    onClose: () -> Unit,
    onPrevious: () -> Unit,
    onNextOrComplete: () -> Unit,
    onSkipAll: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ravenMotionFrameRate(active = isMotionActive, withLayer = false)
            .graphicsLayer {
                val transform = computePredictiveBackTransform(
                    progress = predictiveProgress.value,
                    swipeEdge = predictiveSwipeEdge,
                    motionReduced = motionReduced,
                )
                scaleX = transform.scale
                scaleY = transform.scale
                alpha = transform.alpha
                translationX = transform.translationXFraction * size.width
            },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TutorialHeaderRow(
            featureTitle = featureTitle,
            onClose = onClose,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TutorialScrollableStepBody(
                steps = steps,
                clampedIndex = clampedIndex,
                motionReduced = motionReduced,
            )
        }

        TutorialFooterActions(
            canGoBack = clampedIndex > 0,
            isLastStep = isLastStep,
            onPrevious = onPrevious,
            onNextOrComplete = onNextOrComplete,
            onSkipAll = onSkipAll,
        )
    }
}

@Composable
private fun TutorialScrollableStepBody(
    steps: List<RavenTutorialStep>,
    clampedIndex: Int,
    motionReduced: Boolean,
) {
    AnimatedContent(
        targetState = clampedIndex,
        transitionSpec = {
            tutorialStepContentTransform(
                forward = targetState >= initialState,
                motionReduced = motionReduced,
            )
        },
        label = "ravenTutorialStep",
    ) { activeIndex ->
        TutorialStepCard(step = steps[activeIndex.coerceIn(0, steps.lastIndex)])
    }

    if (steps.size > 1) {
        TutorialStepDots(
            count = steps.size,
            activeIndex = clampedIndex,
            motionReduced = motionReduced,
        )
    }
}
