package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular

/** Canonical HarmonyOS v5.0 hairline divider. */
@Composable
fun RavenDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = LocalRavenColors.current.hairline,
    )
}

/**
 * Canonical HarmonyOS v5.0 interactive list/settings row (`minHeight = 56dp`), supporting
 * desktop hover highlights and keyboard focus ring.
 */
@Composable
fun RavenListItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val interactive = onClick != null && enabled
    val bgColor = if (hovered && interactive) colors.interactiveHover else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CardShape, enabled = interactive)
            .clip(RavenShapes.CardShape)
            .background(bgColor)
            .hoverable(interactionSource, enabled = interactive)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Item),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            RavenIcon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (enabled) colors.inkSecondary else colors.inkTertiary,
                size = 22.dp,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.TextTight),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.inkPrimary else colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke()
    }
}

/** Full-row toggleable settings switch (`minHeight = 56dp`) styled with HarmonyOS cosmic blue. */
@Composable
fun RavenSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    RavenListItem(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
        modifier = modifier,
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.onBrandFill,
                    checkedTrackColor = colors.brandFill,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = colors.inkSecondary,
                    uncheckedTrackColor = colors.surface3,
                    uncheckedBorderColor = colors.controlStroke,
                ),
            )
        },
    )
}

/** Settings slider row displaying tabular numeric readout aligned to HarmonyOS v5.0 tokens. */
@Composable
fun RavenSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    valueLabel: String? = null,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.inkPrimary else colors.inkTertiary,
            )
            if (!valueLabel.isNullOrBlank()) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = colors.brandText,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = colors.onBrandFill,
                activeTrackColor = colors.brandFill,
                inactiveTrackColor = colors.surface3,
            ),
        )
    }
}
