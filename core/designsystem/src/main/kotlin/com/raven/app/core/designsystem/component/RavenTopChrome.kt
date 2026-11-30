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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

/**
 * Refined OLED / frosted top app bar with Apple HIG spacing, Edge-to-Edge soft status-bar and
 * bottom edge transitions, optical variable-font title morphing (`collapseFraction`), 200% font
 * scale resilience, and specular bottom hairline separator.
 */
@Composable
fun RavenTopBar(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    frosted: Boolean = false,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    collapseFraction: Float = 0f,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency, enabled = frosted)
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val baseTitleStyle = MaterialTheme.typography.titleLarge
    val collapsedTitleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = baseTitleStyle,
        emphasizedStyle = collapsedTitleStyle,
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    val topStatusScrim = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.44f), Color.Transparent),
        )
    }

    val barBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (showFeather && applyStatusBarsPadding) {
                Box(modifier = Modifier.matchParentSize().background(topStatusScrim))
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (navigationIcon != null) {
                        navigationIcon()
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        when {
                            titleContent != null -> titleContent()
                            !title.isNullOrBlank() -> {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = title,
                                        style = resolvedTitleStyle,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    if (!subtitle.isNullOrBlank()) {
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall.tabular(),
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        content = actions,
                    )
                }
                RavenTopBarBottomEdge(
                    showBottomHairline = showBottomHairline,
                    showFeather = showFeather,
                )
            }
        }
    }

    if (frosted) {
        RavenFrostedBox(
            modifier = modifier.fillMaxWidth(),
            shape = RectangleShape,
            reduceTransparency = reduceTransparency,
            borderWidth = 0.dp,
            borderColor = Color.Transparent,
            tier = RavenMaterialTier.THIN,
        ) {
            barBody()
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(colors.canvas),
        ) {
            barBody()
        }
    }
}

@Composable
private fun RavenTopBarBottomEdge(
    showBottomHairline: Boolean,
    showFeather: Boolean,
) {
    val colors = LocalRavenColors.current
    val bottomSpecularHairline = remember(colors.hairline, colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(colors.hairline, colors.lightRimTop, colors.hairline),
        )
    }
    val bottomSoftFeather = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.24f), Color.Transparent),
        )
    }
    when {
        showBottomHairline && showFeather -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(bottomSpecularHairline),
            )
        }
        showBottomHairline -> {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.hairline,
            )
        }
        showFeather -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .background(bottomSoftFeather),
            )
        }
    }
}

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
    val kindGlyph = when (mediaKind) {
        MediaKind.VIDEO -> RavenMorphIcons.Movie
        MediaKind.COMIC, MediaKind.SERIAL_COMIC -> RavenMorphIcons.Book
        MediaKind.PHOTO -> RavenMorphIcons.Photo
        MediaKind.AUDIO -> RavenMorphIcons.VolumeOn
    }
    val kindDotColor by animateColorAsState(
        targetValue = when (mediaKind) {
            MediaKind.VIDEO -> colors.crimson
            MediaKind.COMIC, MediaKind.SERIAL_COMIC -> colors.inkPrimary
            MediaKind.PHOTO -> colors.inkSecondary
            MediaKind.AUDIO -> colors.crimson
        },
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
    val kindLabel = when (mediaKind) {
        MediaKind.VIDEO -> "视频站点"
        MediaKind.COMIC -> "漫画站点"
        MediaKind.SERIAL_COMIC -> "连载漫画站点"
        MediaKind.PHOTO -> "写真站点"
        MediaKind.AUDIO -> "音声站点"
    }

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

/**
 * Minimalist Raven wordmark with signature Raven Crimson dot accent.
 */
@Composable
fun RavenBrandWordmark(
    modifier: Modifier = Modifier,
    title: String = "RAVEN",
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
        )
        Box(
            modifier = Modifier.padding(bottom = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!reduceTransparency) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(colors.accentGlow.copy(alpha = 0.28f)),
                )
            }
            RavenLivingBrandDot(size = 5.dp, color = colors.crimson)
        }
    }
}
