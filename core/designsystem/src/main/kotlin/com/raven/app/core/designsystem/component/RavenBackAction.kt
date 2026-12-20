package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenLiquidGlassPress

/**
 * Unified HarmonyOS Immersive Light top-bar back droplet orb (`40dp` visual crystal circle inside a
 * guaranteed `>= 48dp` touch target) with buoyant liquid-swell press physics.
 */
@Composable
fun RavenBackAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "返回",
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .ravenTouchTarget(minSize = 48.dp)
            .size(48.dp)
            .ravenLiquidGlassPress(interactionSource = interaction, swellScale = 1.06f)
            .semantics { this.contentDescription = contentDescription }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (reduceTransparency) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .ravenFocusRing(focused = isFocused, shape = CircleShape)
                    .clip(CircleShape)
                    .background(colors.surface2, CircleShape)
                    .border(1.dp, colors.outlineSubtle, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(21.dp))
            }
        } else {
            RavenGlassSurface(
                modifier = Modifier.size(40.dp).ravenFocusRing(focused = isFocused, shape = CircleShape),
                variant = RavenGlassVariant.Regular,
                tier = RavenMaterialTier.REGULAR,
                shape = CircleShape,
                borderColor = colors.lightRimTop,
                borderWidth = 0.55.dp,
                contentAlignment = Alignment.Center,
                refractionCornerRadius = 20.dp,
            ) {
                Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(21.dp))
            }
        }
    }
}
