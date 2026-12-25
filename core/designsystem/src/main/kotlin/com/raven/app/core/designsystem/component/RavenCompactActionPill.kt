package com.raven.app.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

/**
 * Visual tone for [RavenCompactActionPill] and [RavenCompactTagPill].
 * Every tone enforces WCAG 2.1 AA (`>= 4.5:1`) foreground/background contrast across HarmonyOS Dark,
 * Light theme, and [LocalReduceTransparency] states.
 */
enum class RavenCompactPillTone {
    /** Standard Dark surface (`surface2`) with `inkPrimary`. */
    Neutral,
    /** Translucent HUD backdrop (`badgeBackdrop`, or opaque `surface2` under reduced transparency). */
    Overlay,
    /** Filled brand crimson (`crimsonFill`) with `inkPrimary` (`>= 4.78:1` AA). */
    Accent,
    /** High-contrast cinema pill (`primaryCtaContainer` + `primaryCtaInk`). */
    HighContrast,
}

@Immutable
internal data class RavenCompactPillColors(
    val container: Color,
    val content: Color,
    val border: Color,
)

internal fun resolveCompactPillColors(
    colors: RavenExtendedColors,
    tone: RavenCompactPillTone,
    selected: Boolean,
    emphasized: Boolean,
    enabled: Boolean,
    reduceTransparency: Boolean,
): RavenCompactPillColors {
    if (!enabled) {
        return RavenCompactPillColors(
            container = colors.surface1,
            content = colors.inkTertiary,
            border = if (reduceTransparency) colors.outlineSubtle else colors.hairline,
        )
    }
    val effectiveTone = when {
        emphasized -> RavenCompactPillTone.Accent
        selected -> RavenCompactPillTone.HighContrast
        else -> tone
    }
    return when (effectiveTone) {
        RavenCompactPillTone.Neutral -> RavenCompactPillColors(
            container = colors.surface2,
            content = colors.inkPrimary,
            border = if (reduceTransparency) colors.outlineSubtle else colors.hairline,
        )
        RavenCompactPillTone.Overlay -> RavenCompactPillColors(
            container = if (reduceTransparency) colors.surface2 else colors.badgeBackdrop,
            content = colors.inkPrimary,
            border = if (reduceTransparency) colors.controlStroke else colors.rimHighlight,
        )
        RavenCompactPillTone.Accent -> RavenCompactPillColors(
            container = colors.crimsonFill,
            content = colors.onCrimsonFill,
            border = if (reduceTransparency) colors.crimson else colors.lightRimTop,
        )
        RavenCompactPillTone.HighContrast -> RavenCompactPillColors(
            container = colors.primaryCtaContainer,
            content = colors.primaryCtaInk,
            border = Color.Transparent,
        )
    }
}

/**
 * Compact interactive pill with guaranteed `>= 48dp` invisible touch target wrapping a crisp
 * `28dp` visual capsule. Replaces ad-hoc `< 48dp` pills across player speed/quality controls,
 * reader HUD triggers, and dense action rows. Pass [selected] for a selectable option and omit it
 * for a plain action.
 */
@Composable
fun RavenCompactActionPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    emphasized: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null,
    tone: RavenCompactPillTone = RavenCompactPillTone.Neutral,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val isSelected = selected == true
    val palette = resolveCompactPillColors(
        colors = colors,
        tone = tone,
        selected = isSelected,
        emphasized = emphasized,
        enabled = enabled,
        reduceTransparency = reduceTransparency,
    )
    CompactActionTarget(modifier, selected, emphasized, enabled, onClick, onLongClick) {
        RavenCompactPillVisualRow(text, palette, leadingIcon, trailingIcon, bold = isSelected || emphasized)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CompactActionTarget(
    modifier: Modifier,
    selected: Boolean?,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = RavenMinTouchTargetSize, minHeight = RavenMinTouchTargetSize)
            .then(modifier)
            .sizeIn(minWidth = RavenMinTouchTargetSize, minHeight = RavenMinTouchTargetSize)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .combinedClickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onLongClick = onLongClick?.let { action -> { feedback.perform(RavenFeedbackEffect.TAP); action() } },
                onClick = {
                    onClick?.let { action ->
                        feedback.perform(if (selected == true || emphasized) RavenFeedbackEffect.TAP else RavenFeedbackEffect.TAB_SWITCH)
                        action()
                    }
                },
            )
            .semantics { selected?.let { this.selected = it } },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Tag-pill convenience variant of [RavenCompactActionPill] with `>= 48dp` invisible hit bounds. */
@Composable
fun RavenCompactTagPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    emphasized: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null,
) {
    RavenCompactActionPill(
        text = label,
        onClick = onClick,
        modifier = modifier,
        selected = selected,
        emphasized = emphasized,
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        onLongClick = onLongClick,
        tone = RavenCompactPillTone.Neutral,
    )
}

@Composable
private fun RavenCompactPillVisualRow(
    text: String,
    palette: RavenCompactPillColors,
    leadingIcon: ImageVector?,
    trailingIcon: ImageVector?,
    bold: Boolean,
) {
    val borderModifier = if (palette.border != Color.Transparent) {
        Modifier.border(0.55.dp, palette.border, RavenShapes.CapsuleShape)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .heightIn(min = 28.dp)
            .clip(RavenShapes.CapsuleShape)
            .background(palette.container)
            .then(borderModifier)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        leadingIcon?.let {
            Icon(imageVector = it, contentDescription = null, tint = palette.content, modifier = Modifier.size(13.dp))
        }
        Text(
            text = text,
            style = RavenTypography.labelSmall.tabular().copy(
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = palette.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        trailingIcon?.let {
            Icon(imageVector = it, contentDescription = null, tint = palette.content, modifier = Modifier.size(13.dp))
        }
    }
}
