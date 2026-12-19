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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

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

    val enter: EnterTransition = rememberScrollToTopEnterTransition(motionReduced)
    val exit: ExitTransition = rememberScrollToTopExitTransition(motionReduced)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = enter,
        exit = exit,
        label = "ravenScrollToTopVisibility",
    ) {
        ScrollToTopOrb(
            colors = colors,
            reduceTransparency = reduceTransparency,
            motionReduced = motionReduced,
            motionBoost = motionBoost,
            interactionSource = interactionSource,
            feedback = feedback,
            contentDescription = contentDescription,
            onClick = onClick,
        )
    }
}

@Composable
private fun rememberScrollToTopEnterTransition(motionReduced: Boolean): EnterTransition {
    return remember(motionReduced) {
        if (motionReduced) {
            EnterTransition.None
        } else {
            scaleIn(
                initialScale = 0.90f,
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = 460f,
                    visibilityThreshold = 0.001f,
                ),
            ) + slideInVertically(
                initialOffsetY = { (it * 0.45f).toInt() },
                animationSpec = spring(
                    dampingRatio = 0.64f,
                    stiffness = 440f,
                    visibilityThreshold = IntOffset.VisibilityThreshold,
                ),
            ) + fadeIn(animationSpec = tween(durationMillis = 140))
        }
    }
}

@Composable
private fun rememberScrollToTopExitTransition(motionReduced: Boolean): ExitTransition {
    return remember(motionReduced) {
        if (motionReduced) {
            ExitTransition.None
        } else {
            scaleOut(
                targetScale = 0.90f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 540f,
                    visibilityThreshold = 0.001f,
                ),
            ) + slideOutVertically(
                targetOffsetY = { (it * 0.40f).toInt() },
                animationSpec = spring(
                    dampingRatio = 0.76f,
                    stiffness = 480f,
                    visibilityThreshold = IntOffset.VisibilityThreshold,
                ),
            ) + fadeOut(animationSpec = tween(durationMillis = 150))
        }
    }
}

@Composable
private fun ScrollToTopOrb(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
    motionReduced: Boolean,
    motionBoost: Boolean,
    interactionSource: MutableInteractionSource,
    feedback: RavenFeedbackController,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val orbFill = remember(colors.surface3, colors.surface1, colors.frostedFallbackScrim, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.frostedFallbackScrim)
        } else {
            Brush.linearGradient(
                0f to colors.surface3.copy(alpha = 0.80f),
                0.5f to colors.surface2.copy(alpha = 0.72f),
                1f to colors.surface1.copy(alpha = 0.86f),
            )
        }
    }
    val orbRim = remember(colors.crimson, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.crimson.copy(alpha = 0.45f))
        } else {
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.52f),
                0.48f to Color.White.copy(alpha = 0.14f),
                1f to Color.White.copy(alpha = 0.28f),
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
            imageVector = RavenIcons.Outlined.KeyboardArrowUp,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(26.dp),
        )
    }
}
