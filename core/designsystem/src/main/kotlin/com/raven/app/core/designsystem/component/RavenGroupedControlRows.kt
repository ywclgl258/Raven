package com.raven.app.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.tabular

/**
 * Full-row toggleable switch row designed for [RavenGroupedSection].
 */
@Composable
fun RavenGroupedSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    enabled: Boolean = true,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    RavenGroupedRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconTint = iconTint,
        iconContainerColor = iconContainerColor,
        enabled = enabled,
        interactionSource = interactionSource,
        interactive = true,
        modifier = modifier
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { nextChecked ->
                    feedback.perform(
                        if (nextChecked) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onCheckedChange(nextChecked)
                },
            ),
        trailingContent = {
            RavenSwitch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                interactionSource = interactionSource,
            )
        },
    )
}

/**
 * Grouped slider row with live tabular value readout for playback speed, seek step, brightness,
 * and reader crop controls inside [RavenGroupedSection].
 */
@Composable
fun RavenGroupedSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueLabel: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                RavenGroupedRowIconBadge(icon, if (enabled) iconTint else colors.inkQuaternary, iconContainerColor)
                Spacer(modifier = Modifier.width(8.dp))
            }
            RavenGroupedRowLabels(
                title, subtitle, if (enabled) colors.inkPrimary else colors.inkQuaternary, enabled, subtitleMaxLines = 2,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = if (enabled) colors.inkPrimary else colors.inkQuaternary,
                maxLines = 1,
            )
        }

        RavenSlider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = {
                feedback.perform(RavenFeedbackEffect.TAP)
                onValueChangeFinished?.invoke()
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = title
                    stateDescription = valueLabel
                },
        )
    }
}
