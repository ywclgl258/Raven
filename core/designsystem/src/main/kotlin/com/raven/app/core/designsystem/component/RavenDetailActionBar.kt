package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Immutable
data class RavenDetailActionItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val testTag: String? = null,
    val feedbackEffect: RavenFeedbackEffect = RavenFeedbackEffect.TAP,
    val celebrateActivation: Boolean = false,
    val onClick: () -> Unit,
    val iconContent: (@Composable (tint: Color, modifier: Modifier) -> Unit)? = null,
)

/**
 * Maximum number of equal-weight slots rendered by [RavenDetailActionBar]
 * (DESIGN_SYSTEM v3.2 §8.3 action grading: one primary CTA + a single row of core actions).
 */
const val RAVEN_DETAIL_ACTION_MAX_SLOTS: Int = 5

/**
 * Unified single-row detail action bar (`<= 5` equal-weight slots, `>= 52dp` touch target)
 * keeping primary media controls calm and focused while routing secondary actions to a sheet.
 *
 * At most [RAVEN_DETAIL_ACTION_MAX_SLOTS] actions are rendered; any extra action is silently
 * dropped (the first ones win) instead of throwing, so existing call sites stay safe.
 */
@Composable
fun RavenDetailActionBar(
    actions: List<RavenDetailActionItem>,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    if (actions.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.take(RAVEN_DETAIL_ACTION_MAX_SLOTS).forEach { action ->
            RavenDetailActionSlot(
                action = action,
                frosted = frosted,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RavenDetailActionSlot(
    action: RavenDetailActionItem,
    frosted: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val burst = rememberRavenLikeBurst(action.celebrateActivation && action.enabled)
    val interactionSource = remember { MutableInteractionSource() }
    val iconScale by animateFloatAsState(
        targetValue = if (action.active && !action.celebrateActivation) 1.10f else 1.0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        },
        label = "ravenDetailActionIconScale",
    )
    val tint = when {
        !action.enabled -> colors.inkTertiary
        action.active -> colors.crimson
        else -> colors.inkPrimary
    }
    val surfaceModifier = detailActionSurfaceModifier(frosted, action.active)

    Column(
        modifier = modifier
            .then(action.testTag?.let { Modifier.testTag(it) } ?: Modifier)
            .heightIn(min = 52.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = action.enabled)
            .then(surfaceModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = action.enabled,
                role = Role.Button,
                onClick = {
                    feedback.perform(action.feedbackEffect)
                    if (!action.active) burst?.play()
                    action.onClick()
                },
            )
            .padding(horizontal = RavenSpacing.Tight, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
    ) {
        val iconModifier = Modifier
            .ravenLikeBurst(burst, colors.crimson)
            .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
        RavenDetailActionGlyph(action, tint, iconModifier)
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (action.active) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun detailActionSurfaceModifier(frosted: Boolean, active: Boolean): Modifier {
    val colors = LocalRavenColors.current
    val borderColor = if (active) colors.crimson.copy(alpha = 0.45f) else colors.hairline
    return if (frosted) {
        Modifier.ravenFrostedSurface(
            reduceTransparency = LocalReduceTransparency.current,
            shape = RavenShapes.CardShape,
            borderColor = borderColor,
        )
    } else {
        Modifier.ravenCardSurface(borderColor = borderColor)
    }
}

@Composable
private fun RavenDetailActionGlyph(
    action: RavenDetailActionItem,
    tint: Color,
    iconModifier: Modifier,
) {
    if (action.iconContent != null) {
        action.iconContent.invoke(tint, iconModifier)
    } else if (action.icon != null) {
        Icon(
            imageVector = action.icon,
            contentDescription = action.label,
            tint = tint,
            modifier = iconModifier.size(20.dp),
        )
    }
}
