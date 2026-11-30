package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlinx.coroutines.launch

private const val DefaultOffsetThresholdPx = 280

/**
 * Floating scroll-to-top button with spring-driven pop-in and bounce-out transitions.
 * Automatically hides when the target scroll container is near the top.
 */
@Composable
fun RavenScrollToTopButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "回到顶部",
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val motionBoost = rememberRavenMotionBoost(trigger = visible)

    val enter: EnterTransition = remember(motionReduced) {
        if (motionReduced) {
            EnterTransition.None
        } else {
            scaleIn(
                initialScale = 0.45f,
                animationSpec = spring(
                    dampingRatio = 0.58f,
                    stiffness = 460f,
                    visibilityThreshold = 0.001f,
                ),
            ) + slideInVertically(
                initialOffsetY = { (it * 0.7f).toInt() },
                animationSpec = spring(
                    dampingRatio = 0.64f,
                    stiffness = 440f,
                    visibilityThreshold = IntOffset.VisibilityThreshold,
                ),
            ) + fadeIn(animationSpec = tween(durationMillis = 140))
        }
    }

    val exit: ExitTransition = remember(motionReduced) {
        if (motionReduced) {
            ExitTransition.None
        } else {
            scaleOut(
                targetScale = 0.45f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 540f,
                    visibilityThreshold = 0.001f,
                ),
            ) + slideOutVertically(
                targetOffsetY = { (it * 0.65f).toInt() },
                animationSpec = spring(
                    dampingRatio = 0.76f,
                    stiffness = 480f,
                    visibilityThreshold = IntOffset.VisibilityThreshold,
                ),
            ) + fadeOut(animationSpec = tween(durationMillis = 150))
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = enter,
        exit = exit,
        label = "ravenScrollToTopVisibility",
    ) {
        val orbFill = remember(colors.surface3, colors.surface1, colors.frostedFallbackScrim, reduceTransparency) {
            if (reduceTransparency) {
                SolidColor(colors.frostedFallbackScrim)
            } else {
                Brush.verticalGradient(
                    colors = listOf(colors.surface3.copy(alpha = 0.94f), colors.surface1.copy(alpha = 0.96f)),
                )
            }
        }
        val orbRim = remember(colors.lightRimTop, colors.crimson, colors.hairline, reduceTransparency) {
            if (reduceTransparency) {
                SolidColor(colors.crimson.copy(alpha = 0.45f))
            } else {
                Brush.verticalGradient(
                    colors = listOf(colors.lightRimTop, colors.crimson.copy(alpha = 0.48f), colors.hairline),
                )
            }
        }
        Box(
            modifier = Modifier
                .testTag("raven_scroll_to_top_button")
                .ravenMotionFrameRate(active = !motionReduced && motionBoost)
                .size(48.dp)
                .ravenSpringPress(interactionSource = interactionSource)
                .shadow(
                    elevation = 10.dp,
                    shape = CircleShape,
                    ambientColor = colors.crimson.copy(alpha = 0.28f),
                    spotColor = colors.crimson.copy(alpha = 0.34f),
                )
                .clip(CircleShape)
                .background(orbFill)
                .ravenInteractiveLight(
                    interactionSource = interactionSource,
                    shape = CircleShape,
                    glowColor = colors.accentGlow,
                )
                .border(
                    width = 0.75.dp,
                    brush = orbRim,
                    shape = CircleShape,
                )
                .semantics { this.contentDescription = contentDescription }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onClick()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
fun RavenScrollToTopButton(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 1,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(listState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            listState.firstVisibleItemIndex >= itemThreshold ||
                (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > offsetThresholdPx)
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    listState.scrollToItem(0)
                } else {
                    if (listState.firstVisibleItemIndex > 18) {
                        listState.scrollToItem(12)
                    }
                    listState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 2,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(gridState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex >= itemThreshold ||
                (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset > offsetThresholdPx)
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    gridState.scrollToItem(0)
                } else {
                    if (gridState.firstVisibleItemIndex > 24) {
                        gridState.scrollToItem(12)
                    }
                    gridState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    staggeredGridState: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 2,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(staggeredGridState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            staggeredGridState.firstVisibleItemIndex >= itemThreshold ||
                (
                    staggeredGridState.firstVisibleItemIndex == 0 &&
                        staggeredGridState.firstVisibleItemScrollOffset > offsetThresholdPx
                    )
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    staggeredGridState.scrollToItem(0)
                } else {
                    if (staggeredGridState.firstVisibleItemIndex > 24) {
                        staggeredGridState.scrollToItem(12)
                    }
                    staggeredGridState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(scrollState, offsetThresholdPx) {
        derivedStateOf { scrollState.value > offsetThresholdPx }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    scrollState.scrollTo(0)
                } else {
                    scrollState.animateScrollTo(0)
                }
            }
        },
        modifier = modifier,
    )
}
