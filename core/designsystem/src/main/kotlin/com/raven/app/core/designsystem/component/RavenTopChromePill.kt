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
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight

@Composable
internal fun SiteSwitcherPillContent(
    shortName: String,
    kindGlyph: RavenMorphGlyph,
    kindDotColor: Color,
    colors: RavenExtendedColors,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clearAndSetSemantics {}
            .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(kindDotColor),
        )
        RavenMorphIcon(
            glyph = kindGlyph,
            tint = colors.inkSecondary,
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
            tint = colors.inkSecondary,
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
    if (frosted) {
        RavenFrostedBox(
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.lightRimTop,
            tier = RavenMaterialTier.ULTRA_THIN,
        ) {
            Box(
                modifier = Modifier.ravenInteractiveLight(
                    interactionSource = interactionSource,
                    shape = RavenShapes.PillShape,
                    glowColor = colors.interactiveGlow,
                ),
            ) {
                content()
            }
        }
    } else {
        val pillSurfaceBrush = remember(colors.surface3, colors.surface2, colors.surface1, reduceTransparency) {
            if (reduceTransparency) {
                Brush.verticalGradient(listOf(colors.surface2, colors.surface2))
            } else {
                Brush.linearGradient(
                    0f to colors.surface3.copy(alpha = 0.72f),
                    0.5f to colors.surface2.copy(alpha = 0.62f),
                    1f to colors.surface1.copy(alpha = 0.76f),
                )
            }
        }
        val pillRimBrush = remember(colors.outlineSubtle, reduceTransparency) {
            if (reduceTransparency) {
                Brush.verticalGradient(listOf(colors.outlineSubtle, colors.outlineSubtle))
            } else {
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.44f),
                    0.48f to Color.White.copy(alpha = 0.12f),
                    1f to Color.White.copy(alpha = 0.24f),
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(pillSurfaceBrush)
                .ravenInteractiveLight(
                    interactionSource = interactionSource,
                    shape = RavenShapes.PillShape,
                    glowColor = colors.interactiveGlow,
                )
                .border(width = 0.75.dp, brush = pillRimBrush, shape = RavenShapes.PillShape),
        ) {
            content()
        }
    }
}
