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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphGlyph
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenLiquidGlassPress

@Composable
internal fun SiteSwitcherPillContent(
    shortName: String,
    kindGlyph: RavenMorphGlyph,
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
        RavenMorphIcon(
            glyph = kindGlyph,
            tint = colors.inkPrimary.copy(alpha = 0.85f),
            size = 15.dp,
            strokeWidth = 1.5.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
        Text(
            text = shortName,
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        RavenMorphIcon(
            glyph = RavenMorphIcons.ChevronDown,
            tint = colors.inkPrimary.copy(alpha = 0.78f),
            size = 18.dp,
        )
    }
}

@Composable
internal fun SiteSwitcherPillSurface(
    frosted: Boolean,
    reduceTransparency: Boolean,
    interactionSource: MutableInteractionSource,
    colors: RavenExtendedColors,
    content: @Composable () -> Unit,
) {
    if (reduceTransparency) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.CapsuleShape)
                .background(colors.surface2, RavenShapes.CapsuleShape)
                .border(1.dp, colors.outlineSubtle, RavenShapes.CapsuleShape),
        ) { content() }
        return
    }
    RavenGlassSurface(
        modifier = Modifier.ravenLiquidGlassPress(interactionSource = interactionSource, swellScale = 1.045f),
        variant = if (frosted) RavenGlassVariant.Clear else RavenGlassVariant.Regular,
        tier = if (frosted) RavenMaterialTier.THIN else RavenMaterialTier.REGULAR,
        shape = RavenShapes.CapsuleShape,
        borderColor = colors.lightRimTop,
        borderWidth = 0.55.dp,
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
