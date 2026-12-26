package com.raven.app.shared.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalMotionReduced
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenDuration
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular

/** Semantic tone palette for [RavenStatusPill]. */
enum class RavenStatusTone {
    NEUTRAL,
    BRAND,
    SUCCESS,
    WARNING,
    ERROR,
}

/**
 * Canonical HarmonyOS v5.0 borderless tonal capsule filter chip with `48dp` hit target,
 * subtle animated selection state (honoring [LocalMotionReduced]), hover feedback on Desktop,
 * and keyboard focus ring.
 */
@Composable
fun RavenFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val targetContainer = when {
        selected -> colors.brandFill
        hovered && enabled -> colors.surface3
        else -> colors.surface2
    }
    val targetInk = when {
        !enabled -> colors.inkTertiary
        selected -> colors.onBrandFill
        else -> colors.inkPrimary
    }
    val containerColor = if (motionReduced) {
        targetContainer
    } else {
        animateColorAsState(targetContainer, tween(RavenDuration.Chip)).value
    }
    val inkColor = if (motionReduced) {
        targetInk
    } else {
        animateColorAsState(targetInk, tween(RavenDuration.Chip)).value
    }
    val border = if (hovered && enabled && !selected) BorderStroke(1.dp, colors.hairline) else null

    Surface(
        shape = RavenShapes.CapsuleShape,
        color = containerColor,
        border = border,
        modifier = modifier
            .heightIn(min = 36.dp)
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CapsuleShape, enabled = enabled)
            .clip(RavenShapes.CapsuleShape)
            .hoverable(interactionSource, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Checkbox,
                onClick = onClick,
            )
            .semantics { this.selected = selected },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Inline),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                RavenIcon(imageVector = leadingIcon, contentDescription = null, tint = inkColor, size = 16.dp)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = inkColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Compact `4dp` badge for tags, resolution labels, media kind tags, and page counters. */
@Composable
fun RavenTagBadge(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val bg = if (emphasized) colors.brandFill else colors.badgeBackdrop
    val ink = if (emphasized) colors.onBrandFill else colors.inkPrimary
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RavenShapes.BadgeShape)
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Semantic status pill mapped strictly to HarmonyOS v5.0 container/onContainer tokens. */
@Composable
fun RavenStatusPill(
    text: String,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val (bg, ink) = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.surface3 to colors.inkSecondary
        RavenStatusTone.BRAND -> colors.interactiveSelect to colors.brandText
        RavenStatusTone.SUCCESS -> colors.successContainer to colors.onSuccessContainer
        RavenStatusTone.WARNING -> colors.warningContainer to colors.onWarningContainer
        RavenStatusTone.ERROR -> colors.errorContainer to colors.onErrorContainer
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RavenShapes.CapsuleShape)
            .background(bg)
            .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
    )
}
