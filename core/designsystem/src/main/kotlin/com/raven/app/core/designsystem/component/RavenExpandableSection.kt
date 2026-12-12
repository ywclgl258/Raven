package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

private const val ExpandFadeInMillis = 150
private const val ExpandFadeOutMillis = 110
private const val SpatialSpringDamping = 0.86f
private const val SpatialSpringStiffness = 380f

/**
 * Inset grouped accordion: a [RavenGroupedRow] header plus content that expands with synchronized
 * velocity-inheriting spring physics. Rapid toggling redirects smoothly without abrupt stops.
 *
 * [modifier] applies to the header row (keeps existing test tags tappable). Honors
 * [LocalMotionReduced] by switching content instantly without a chevron spin.
 */
@Composable
fun RavenExpandableSection(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 2,
    value: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    expandLabel: String = "展开",
    collapseLabel: String = "收起",
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val transition = updateTransition(expanded, label = "ravenExpandableSection")
    val isAnimating = !motionReduced && transition.isRunning
    val chevronRotation by transition.animateFloat(
        transitionSpec = { if (motionReduced) snap() else RavenMotion.interactiveSpringSpec() },
        label = "ravenExpandableChevron",
    ) { open -> if (open) 180f else 0f }

    val (enterTransition, exitTransition) = rememberExpandableSectionTransitions(motionReduced)

    Column(modifier = Modifier.fillMaxWidth()) {
        RavenGroupedRow(
            title = title,
            subtitle = subtitle,
            subtitleMaxLines = subtitleMaxLines,
            value = value,
            icon = icon,
            enabled = enabled,
            onClick = { onExpandedChange(!expanded) },
            modifier = modifier.semantics {
                role = Role.Button
                stateDescription = if (expanded) "已展开" else "已折叠"
            },
            trailingContent = {
                Icon(
                    imageVector = RavenIcons.Outlined.ExpandMore,
                    contentDescription = if (expanded) collapseLabel else expandLabel,
                    tint = colors.inkSecondary,
                    modifier = Modifier
                        .ravenMotionFrameRate(active = isAnimating, withLayer = false)
                        .graphicsLayer { rotationZ = chevronRotation },
                )
            },
        )

        transition.AnimatedVisibility(
            visible = { it },
            enter = enterTransition,
            exit = exitTransition,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .ravenMotionFrameRate(active = isAnimating),
                content = content,
            )
        }
    }
}

@Composable
private fun rememberExpandableSectionTransitions(
    motionReduced: Boolean,
): Pair<EnterTransition, ExitTransition> {
    val enterTransition = remember(motionReduced) {
        if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(
                animationSpec = spring(
                    dampingRatio = SpatialSpringDamping,
                    stiffness = SpatialSpringStiffness,
                    visibilityThreshold = IntSize.VisibilityThreshold,
                ),
                expandFrom = Alignment.Top,
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = ExpandFadeInMillis,
                    easing = RavenMotion.HarmonyStandardEasing,
                ),
            )
        }
    }
    val exitTransition = remember(motionReduced) {
        if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(
                animationSpec = spring(
                    dampingRatio = SpatialSpringDamping,
                    stiffness = SpatialSpringStiffness,
                    visibilityThreshold = IntSize.VisibilityThreshold,
                ),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = ExpandFadeOutMillis,
                    easing = RavenMotion.HarmonyStandardEasing,
                ),
            )
        }
    }
    return enterTransition to exitTransition
}
