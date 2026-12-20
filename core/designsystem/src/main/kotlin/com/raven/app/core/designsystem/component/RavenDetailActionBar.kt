package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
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
import com.raven.app.core.designsystem.theme.tabular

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
        modifier = modifier.fillMaxWidth().detailActionSurface(frosted).padding(horizontal = RavenSpacing.Tight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.take(RAVEN_DETAIL_ACTION_MAX_SLOTS).forEach { action ->
            RavenDetailActionSlot(
                action = action,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RavenDetailActionSlot(
    action: RavenDetailActionItem,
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

    Column(
        modifier = modifier
            .then(action.testTag?.let { Modifier.testTag(it) } ?: Modifier)
            .heightIn(min = 52.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = action.enabled)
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
            .padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
    ) {
        val iconModifier = Modifier
            .ravenLikeBurst(burst, colors.crimson)
            .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
        RavenDetailActionGlyph(action, tint, iconModifier)
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (action.active) colors.crimsonText else colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Modifier.detailActionSurface(frosted: Boolean): Modifier {
    val colors = LocalRavenColors.current
    val borderColor = colors.hairline
    return if (frosted) {
        ravenFrostedSurface(
            reduceTransparency = LocalReduceTransparency.current,
            shape = RavenShapes.CardShape,
            borderColor = borderColor,
        )
    } else {
        ravenCardSurface(borderColor = borderColor)
    }
}

@Composable
private fun RavenDetailActionGlyph(
    action: RavenDetailActionItem,
    tint: Color,
    modifier: Modifier,
) {
    if (action.iconContent != null) {
        action.iconContent.invoke(tint, modifier)
    } else if (action.icon != null) {
        Icon(
            imageVector = action.icon,
            contentDescription = action.label,
            tint = tint,
            modifier = modifier.size(20.dp),
        )
    }
}

fun ravenFavoriteAction(
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
): RavenDetailActionItem = RavenDetailActionItem(
    id = "favorite",
    label = if (isFavorite) "已收藏" else "收藏",
    active = isFavorite,
    feedbackEffect = if (isFavorite) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
    celebrateActivation = true,
    onClick = onToggleFavorite,
) { tint, iconModifier ->
    RavenMorphIcon(
        glyph = if (isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
        contentDescription = if (isFavorite) "已收藏" else "收藏",
        tint = tint,
        size = 20.dp,
        springPreset = MorphSpringPreset.BOUNCY,
        modifier = iconModifier,
    )
}

/** Keep the main action legible when a resume position and a secondary action are both present. */
@Composable
fun RavenWorkPrimaryAction(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    loading: Boolean = false,
    secondary: (@Composable () -> Unit)? = null,
) {
    val primary = @Composable { width: Modifier ->
        RavenPrimaryButton(
            text = text,
            onClick = onClick,
            modifier = width.then(modifier),
            enabled = enabled,
            loading = loading,
            size = RavenButtonSize.Large,
            variant = if (active) RavenPrimaryButtonVariant.Crimson else RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Item),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(RavenSpacing.Inline))
            RavenAnimatedLabel(text = text, contentAlignment = Alignment.CenterStart) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.tabular().copy(fontWeight = FontWeight.Bold),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    if (secondary == null) {
        primary(Modifier.fillMaxWidth())
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.5f) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            ) {
                primary(Modifier.fillMaxWidth())
                secondary()
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            ) {
                primary(Modifier.weight(1f))
                secondary()
            }
        }
    }
}
