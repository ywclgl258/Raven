package com.raven.app.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun HeroActionRow(
    primaryActionLabel: String,
    watchLaterLabel: String,
    longestWatchLabel: Int,
    saved: Boolean,
    onPlayClick: () -> Unit,
    onWatchLaterClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.widthIn(max = RavenLayout.ButtonMaxWidth).fillMaxWidth()) {
        // Reserve the longer toggle label so saving never moves the primary action.
        val style = MaterialTheme.typography.labelLarge
        val em = with(LocalDensity.current) { style.fontSize.toDp() }
        val available = maxWidth - 12.dp
        val primaryMin = em * primaryActionLabel.length + 24.dp
        val watchMin = em * longestWatchLabel + 48.dp
        val iconOnly = available < primaryMin + watchMin
        val watchWidth = if (iconOnly) 48.dp else maxOf(watchMin, available / 2).coerceAtMost(available - primaryMin)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeroPlayButton(primaryActionLabel, available - watchWidth >= primaryMin + 26.dp, onPlayClick)
            HeroWatchLaterButton(watchLaterLabel, saved, iconOnly, onWatchLaterClick, Modifier.width(watchWidth))
        }
    }
}

@Composable
private fun RowScope.HeroPlayButton(label: String, showIcon: Boolean, onClick: () -> Unit) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = {
            feedback.perform(RavenFeedbackEffect.TAP)
            onClick()
        },
        interactionSource = interaction,
        shape = RavenShapes.CapsuleShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primaryCtaContainer,
            contentColor = colors.primaryCtaInk,
        ),
        modifier = Modifier
            .weight(1f)
            .heroActionModifier(interaction)
            .testTag("hero_play_cta"),
    ) {
        if (showIcon) {
            Icon(RavenIcons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroWatchLaterButton(
    label: String,
    saved: Boolean,
    iconOnly: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interaction = remember { MutableInteractionSource() }
    RavenFrostedBox(
        shape = RavenShapes.CapsuleShape,
        reduceTransparency = LocalReduceTransparency.current,
        borderColor = colors.rimHighlight,
        borderWidth = 0.75.dp,
        tier = RavenMaterialTier.REGULAR,
        modifier = modifier
            .heroActionModifier(interaction)
            .ravenBurstFeedback(trigger = saved, burstColor = colors.crimson)
            .semantics {
                selected = saved
                if (iconOnly) contentDescription = label
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(if (saved) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE)
                    onClick()
                },
            )
            .testTag("hero_watch_later_cta"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenMorphToggleIcon(
                active = saved,
                activeGlyph = RavenMorphIcons.Check,
                inactiveGlyph = RavenMorphIcons.Plus,
                activeTint = colors.crimson,
                inactiveTint = colors.secondaryCtaInk,
                size = 18.dp,
                strokeWidth = 2.dp,
                springPreset = MorphSpringPreset.BOUNCY,
                scaleKick = true,
            )
            if (!iconOnly) {
                Spacer(modifier = Modifier.width(6.dp))
                RavenSlidingText(label, style = MaterialTheme.typography.labelLarge, color = colors.secondaryCtaInk)
            }
        }
    }
}

@Composable
private fun Modifier.heroActionModifier(interaction: MutableInteractionSource): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    return this
        .heightIn(min = 48.dp)
        .ravenElevation(RavenElevationLevel.Control, cornerRadius = 24.dp)
        .ravenFocusRing(focused = focused, shape = RavenShapes.CapsuleShape)
        .ravenSpringPress(interactionSource = interaction)
}
