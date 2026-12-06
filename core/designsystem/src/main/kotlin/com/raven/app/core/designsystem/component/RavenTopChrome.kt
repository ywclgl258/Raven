package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

/**
 * Compact site-switcher pill displaying a subtle [MediaKind] indicator, the active site's
 * [SiteDescriptor.shortName], and a dropdown chevron inside a guaranteed `>= 48dp` touch target.
 */
@Composable
fun RavenSiteSwitcherPill(
    site: SiteDescriptor,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    RavenSiteSwitcherPill(
        shortName = site.shortName,
        mediaKind = site.primaryKind,
        onClick = onClick,
        modifier = modifier,
        frosted = frosted,
    )
}

/**
 * String-based overload of [RavenSiteSwitcherPill] for lightweight states or previews.
 */
@Composable
fun RavenSiteSwitcherPill(
    shortName: String,
    mediaKind: MediaKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val kindGlyph = siteKindGlyph(mediaKind)
    val kindDotColor by animateColorAsState(
        targetValue = siteKindDotColor(mediaKind, colors),
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenSiteSwitcherKindDotColor",
    )
    val kindLabel = siteKindLabel(mediaKind)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSquashPress(interactionSource = interactionSource)
            .semantics { contentDescription = "切换站点：$shortName（$kindLabel）" }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            )
            .testTag("raven_site_switcher_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        val pillContent: @Composable () -> Unit = {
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
                    pillContent()
                }
            }
        } else {
            val pillSurfaceBrush = remember(colors.surface2, colors.surface1, reduceTransparency) {
                if (reduceTransparency) {
                    Brush.verticalGradient(listOf(colors.surface2, colors.surface2))
                } else {
                    Brush.verticalGradient(listOf(colors.surface2, colors.surface1))
                }
            }
            val pillRimBrush = remember(colors.lightRimTop, colors.hairline, reduceTransparency) {
                if (reduceTransparency) {
                    Brush.verticalGradient(listOf(colors.outlineSubtle, colors.outlineSubtle))
                } else {
                    Brush.verticalGradient(listOf(colors.lightRimTop, colors.hairline))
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
                    .border(width = 0.5.dp, brush = pillRimBrush, shape = RavenShapes.PillShape),
            ) {
                pillContent()
            }
        }
    }
}

private fun siteKindGlyph(kind: MediaKind) = when (kind) {
    MediaKind.VIDEO -> RavenMorphIcons.Movie
    MediaKind.COMIC, MediaKind.SERIAL_COMIC, MediaKind.NOVEL -> RavenMorphIcons.Book
    MediaKind.PHOTO -> RavenMorphIcons.Photo
    MediaKind.AUDIO -> RavenMorphIcons.VolumeOn
}

private fun siteKindDotColor(kind: MediaKind, colors: com.raven.app.core.designsystem.theme.RavenExtendedColors) = when (kind) {
    MediaKind.VIDEO, MediaKind.AUDIO -> colors.crimson
    MediaKind.COMIC, MediaKind.SERIAL_COMIC, MediaKind.NOVEL -> colors.inkPrimary
    MediaKind.PHOTO -> colors.inkSecondary
}

private fun siteKindLabel(kind: MediaKind): String = when (kind) {
    MediaKind.VIDEO -> "视频站点"
    MediaKind.COMIC -> "漫画站点"
    MediaKind.SERIAL_COMIC -> "连载漫画站点"
    MediaKind.PHOTO -> "写真站点"
    MediaKind.AUDIO -> "音声站点"
    MediaKind.NOVEL -> "轻小说站点"
}
