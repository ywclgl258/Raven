package com.raven.app.core.designsystem.component

import android.os.Build
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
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

/**
 * Single instructional step inside a first-use feature tutorial.
 */
@Immutable
data class RavenTutorialStep(
    val title: String,
    val description: String,
    val icon: ImageVector = Icons.Outlined.AutoAwesome,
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

        val enterTransition = remember(motionReduced) {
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
        val exitTransition = remember(motionReduced) {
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
                    onClose = onComplete,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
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

                TutorialFooterActions(
                    canGoBack = clampedIndex > 0,
                    isLastStep = isLastStep,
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
    }
}

@Composable
private fun TutorialHeaderRow(
    featureTitle: String,
    onClose: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "功能导览",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.crimson,
                    maxLines = 1,
                )
            }
            Text(
                text = featureTitle,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
            )
        }
        RavenIconButton(
            icon = Icons.Outlined.Close,
            contentDescription = "关闭引导",
            onClick = onClose,
            tint = colors.inkSecondary,
            iconSize = 18.dp,
        )
    }
}

@Composable
private fun TutorialFooterActions(
    canGoBack: Boolean,
    isLastStep: Boolean,
    onPrevious: () -> Unit,
    onNextOrComplete: () -> Unit,
    onSkipAll: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenButtonRow(
            secondary = if (canGoBack) {
                { buttonModifier ->
                    RavenSecondaryButton(
                        text = "上一步",
                        onClick = onPrevious,
                        modifier = buttonModifier,
                    )
                }
            } else {
                null
            },
            primary = { buttonModifier ->
                RavenPrimaryButton(
                    text = if (isLastStep) "知道了" else "下一步",
                    onClick = onNextOrComplete,
                    modifier = buttonModifier,
                )
            },
        )
        if (onSkipAll != null) {
            RavenTextButton(
                text = "跳过全部引导",
                onClick = onSkipAll,
                tone = RavenTextButtonTone.Neutral,
                size = RavenButtonSize.Small,
            )
        }
    }
}

@Composable
private fun TutorialStepCard(step: RavenTutorialStep) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.75.dp, colors.outlineSubtle, RavenShapes.CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.crimson.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = step.icon,
                    contentDescription = null,
                    tint = colors.crimson,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                if (!step.badge.isNullOrBlank()) {
                    Text(
                        text = step.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.crimson,
                    )
                }
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
            }
        }
        Text(
            text = step.description,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
}

@Composable
private fun TutorialStepDots(
    count: Int,
    activeIndex: Int,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (idx in 0 until count) {
            val active = idx == activeIndex
            val dotWidth by animateDpAsState(
                targetValue = if (active) 18.dp else 6.dp,
                animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
                label = "ravenTutorialDotWidth",
            )
            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = dotWidth, height = 6.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) colors.crimson else colors.outlineSubtle,
                    ),
            )
        }
    }
}

private fun tutorialStepContentTransform(
    forward: Boolean,
    motionReduced: Boolean,
): ContentTransform {
    if (motionReduced) {
        return fadeIn(snap()) togetherWith fadeOut(snap())
    }
    val direction = if (forward) 1 else -1
    val slideSpring = spring(
        dampingRatio = 0.86f,
        stiffness = 440f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )
    return (
        slideInHorizontally(slideSpring) { width -> (width * 0.12f * direction).toInt() } +
            fadeIn(tween(160))
        ) togetherWith (
        slideOutHorizontally(slideSpring) { width -> -(width * 0.12f * direction).toInt() } +
            fadeOut(tween(110))
        )
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun TutorialPredictiveBackObserverApi34(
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
