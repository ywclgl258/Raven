package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes

/** Surface treatment for [RavenIconButton]. */
enum class RavenIconButtonTone {
    STANDARD,
    TONAL,
    OUTLINED,
}

/** Canonical HarmonyOS v5.0 icon wrapper bound to themed content color by default. */
@Composable
fun RavenIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
) {
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size),
    )
}

/** Canonical HarmonyOS v5.0 icon button enforcing `48dp` touch target and focus ring. */
@Composable
fun RavenIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: RavenIconButtonTone = RavenIconButtonTone.STANDARD,
    tint: Color? = null,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedTint = tint ?: when {
        !enabled -> colors.inkTertiary
        else -> colors.inkPrimary
    }
    val containerColor = when (tone) {
        RavenIconButtonTone.STANDARD -> Color.Transparent
        RavenIconButtonTone.TONAL -> colors.surface2
        RavenIconButtonTone.OUTLINED -> colors.secondaryCtaContainer
    }
    val border = if (tone == RavenIconButtonTone.OUTLINED) {
        BorderStroke(1.dp, if (enabled) colors.controlStroke else colors.hairline)
    } else {
        null
    }

    Surface(
        shape = RavenShapes.PillShape,
        color = containerColor,
        border = border,
        modifier = modifier
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.PillShape, enabled = enabled),
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Color.Transparent,
                contentColor = resolvedTint,
                disabledContentColor = colors.inkTertiary,
            ),
            modifier = Modifier.size(40.dp),
        ) {
            RavenIcon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = resolvedTint,
                size = 22.dp,
            )
        }
    }
}
