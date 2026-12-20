package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight

@Composable
internal fun SiteSwitcherPillContent(
    shortName: String,
    kindIcon: ImageVector,
    kindDotColor: Color,
    colors: RavenExtendedColors,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clearAndSetSemantics {}
            .padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.5.dp)
                .clip(CircleShape)
                .background(kindDotColor),
        )
        Icon(
            imageVector = kindIcon,
            contentDescription = null,
            tint = colors.inkPrimary.copy(alpha = 0.88f),
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = shortName,
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = RavenIcons.Outlined.KeyboardArrowDown,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun SiteSwitcherPillSurface(
    frosted: Boolean,
    reduceTransparency: Boolean,
    isFocused: Boolean,
    interactionSource: MutableInteractionSource,
    colors: RavenExtendedColors,
    content: @Composable () -> Unit,
) {
    val focusModifier = Modifier.ravenFocusRing(focused = isFocused, shape = RavenShapes.CapsuleShape)
    if (reduceTransparency) {
        Box(
            modifier = focusModifier
                .clip(RavenShapes.CapsuleShape)
                .background(colors.surface2, RavenShapes.CapsuleShape)
                .border(1.dp, colors.outlineSubtle, RavenShapes.CapsuleShape),
        ) { content() }
        return
    }
    RavenGlassSurface(
        modifier = focusModifier,
        variant = if (frosted) RavenGlassVariant.Clear else RavenGlassVariant.Regular,
        tier = if (frosted) RavenMaterialTier.THIN else RavenMaterialTier.REGULAR,
        shape = RavenShapes.CapsuleShape,
        borderColor = colors.lightRimTop,
        borderWidth = 0.65.dp,
        refractionCornerRadius = 24.dp,
    ) {
        Box(
            modifier = Modifier.ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = RavenShapes.CapsuleShape,
                glowColor = colors.interactiveGlow,
            ),
        ) {
            content()
        }
    }
}
