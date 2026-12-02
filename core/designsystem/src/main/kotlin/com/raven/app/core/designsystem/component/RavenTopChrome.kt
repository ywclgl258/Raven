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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

/**
 * Resolves the effective frosted backdrop fraction (`0f..1f`) for [RavenTopBar].
 *
 * - When [frostedFraction] is `null`, falls back to legacy binary [frosted] (`1f` vs `0f`).
 * - When [frostedFraction] is provided, clamps finite values into `0f..1f` and treats non-finite
 *   values (`NaN` / `Infinity`) safely as `0f`.
 */
fun resolveTopBarFrostedFraction(
    frosted: Boolean,
    frostedFraction: Float?,
): Float = when {
    frostedFraction == null -> if (frosted) 1f else 0f
    !frostedFraction.isFinite() -> 0f
    else -> frostedFraction.coerceIn(0f, 1f)
}

/**
 * Resolves the effective ambient glow alpha (`0f..[RavenMotion.AMBIENT_GLOW_MAX_ALPHA]`) for
 * [RavenTopBar]. In continuous [frostedFraction] mode, scales smoothly with the frosted fraction
 * so transparent Hero overlays never double-stack ambient glow.
 */
fun resolveTopBarAmbientAlpha(
    ambientTintPresent: Boolean,
    ambientGlowAlpha: Float,
    frostedFraction: Float?,
    frosted: Boolean,
): Float {
    if (!ambientTintPresent) return 0f
    val clamped = RavenMotion.clampAmbientGlowAlpha(ambientGlowAlpha)
    if (clamped <= 0f) return 0f
    return if (frostedFraction == null) {
        clamped
    } else {
        clamped * resolveTopBarFrostedFraction(frosted = frosted, frostedFraction = frostedFraction)
    }
}

/**
 * Computes a continuous `0f..1f` top-bar chrome/frost fraction from scroll position.
 *
 * Returns `0f` at the top of item `0`, linearly ramps across `0..[thresholdPx]`, and saturates at
 * `1f` once scrolled past [thresholdPx] or past item `0`.
 */
fun computeScrollChromeFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    thresholdPx: Float,
): Float {
    if (firstVisibleItemIndex < 0) return 0f
    if (!thresholdPx.isFinite() || thresholdPx <= 0f) {
        return if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) 1f else 0f
    }
    if (firstVisibleItemIndex > 0) return 1f
    if (firstVisibleItemScrollOffset <= 0) return 0f
    return (firstVisibleItemScrollOffset.toFloat() / thresholdPx).coerceIn(0f, 1f)
}

/**
 * Remembers a [derivedStateOf] top-bar chrome/frost fraction (`0f..1f`) driven by [listState].
 */
@Composable
fun rememberRavenTopBarScrollFraction(
    listState: LazyListState,
    thresholdDp: Dp = 72.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx() }
    return remember(listState, thresholdPx) {
        derivedStateOf {
            computeScrollChromeFraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }
    }
}

/**
 * Remembers a [derivedStateOf] top-bar chrome/frost fraction (`0f..1f`) driven by [gridState].
 */
@Composable
fun rememberRavenTopBarScrollFraction(
    gridState: LazyStaggeredGridState,
    thresholdDp: Dp = 72.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx() }
    return remember(gridState, thresholdPx) {
        derivedStateOf {
            computeScrollChromeFraction(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }
    }
}

/**
 * Refined OLED / frosted top app bar with Apple HIG spacing, Edge-to-Edge soft status-bar and
 * bottom edge transitions, optical variable-font title morphing (`collapseFraction`), continuous
 * scroll-linked frosting (`frostedFraction`), capped ambient micro-glow (`ambientTint`, strictly
 * `<= 0.18f`), 200% font scale resilience, and specular bottom hairline separator.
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
    frostedFraction: Float? = null,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    titleAlpha: Float = 1f,
    exposeTitleSemantics: Boolean = !titleAlpha.isFinite() || titleAlpha >= 0.5f,
    frostedFractionProvider: (() -> Float)? = null,
    titleAlphaProvider: (() -> Float)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val clampedTitleAlpha = if (titleAlpha.isFinite()) titleAlpha.coerceIn(0f, 1f) else 1f
    val baseTitleStyle = MaterialTheme.typography.titleLarge
    val collapsedTitleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = baseTitleStyle,
        emphasizedStyle = collapsedTitleStyle,
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )

    RavenTopBarContainer(
        modifier = modifier,
        frosted = frosted,
        frostedFraction = frostedFraction,
        frostedFractionProvider = frostedFractionProvider,
        showBottomHairline = showBottomHairline,
        applyStatusBarsPadding = applyStatusBarsPadding,
        ambientTint = ambientTint,
        ambientGlowAlpha = ambientGlowAlpha,
    ) {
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
                        Column(
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                            modifier = Modifier
                                .graphicsLayer {
                                    val rawAlpha = titleAlphaProvider?.invoke() ?: clampedTitleAlpha
                                    alpha = if (rawAlpha.isFinite()) rawAlpha.coerceIn(0f, 1f) else 1f
                                }
                                .then(if (!exposeTitleSemantics) Modifier.clearAndSetSemantics {} else Modifier),
                        ) {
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
    }
}

/**
 * Shared top-bar visual chrome shell backing both [RavenTopBar] and [RavenExpandableSearchTopBar].
 *
 * - When [frostedFraction] is `null`, renders legacy binary solid (`colors.canvas`) or full
 *   [RavenFrostedBox] (`RavenMaterialTier.THIN`) chrome.
 * - When [frostedFraction] is provided, interpolates transparently from `0f` (clear overlay) to
 *   `1f` (optical frosted material or [colors.frostedFallbackScrim] under `LocalReduceTransparency`),
 *   smoothly scaling top status-bar feathering, optional capped [ambientTint] micro-glow, and the
 *   bottom `0.5dp` hairline with zero height jump.
 */
@Composable
internal fun RavenTopBarContainer(
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
    frostedFraction: Float? = null,
    frostedFractionProvider: (() -> Float)? = null,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current

    if (frostedFraction != null || frostedFractionProvider != null) {
        val readFraction: () -> Float = frostedFractionProvider ?: { frostedFraction ?: 0f }
        val spec = RavenMotion.materialSpec(RavenMaterialTier.THIN)
        val showFeather = shouldRenderEdgeToEdgeFeather(
            reduceTransparency = reduceTransparency,
            enabled = true,
        )
        val clampedAmbientMax = if (ambientTint != null) {
            RavenMotion.clampAmbientGlowAlpha(ambientGlowAlpha)
        } else {
            0f
        }
        val bottomSpecularHairline = remember(colors.hairline, colors.lightRimTop) {
            Brush.horizontalGradient(
                colors = listOf(colors.hairline, colors.lightRimTop, colors.hairline),
            )
        }
        Box(
            modifier = modifier
                .fillMaxWidth()
                .drawWithCache {
                    val frostedBrush = if (reduceTransparency) {
                        null
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(
                                colors.surface2.copy(alpha = spec.topAlpha),
                                colors.surface1.copy(alpha = spec.bottomAlpha),
                            ),
                        )
                    }
                    val featherBrush = if (showFeather && applyStatusBarsPadding) {
                        Brush.verticalGradient(
                            colors = listOf(
                                colors.canvas.copy(alpha = 0.44f),
                                Color.Transparent,
                            ),
                        )
                    } else {
                        null
                    }
                    val ambientBrush = if (ambientTint != null && clampedAmbientMax > 0.001f) {
                        val glowRadius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f
                        val glowCenter = Offset(x = size.width * 0.68f, y = size.height * 0.18f)
                        Brush.radialGradient(
                            colors = listOf(
                                ambientTint.copy(alpha = clampedAmbientMax),
                                ambientTint.copy(alpha = clampedAmbientMax * 0.35f),
                                Color.Transparent,
                            ),
                            center = glowCenter,
                            radius = glowRadius,
                        )
                    } else {
                        null
                    }
                    onDrawBehind {
                        val resolvedFraction = resolveTopBarFrostedFraction(
                            frosted = frosted,
                            frostedFraction = readFraction(),
                        )
                        if (resolvedFraction > 0.001f) {
                            if (reduceTransparency) {
                                drawRect(
                                    color = colors.frostedFallbackScrim,
                                    alpha = resolvedFraction,
                                )
                            } else if (frostedBrush != null) {
                                drawRect(brush = frostedBrush, alpha = resolvedFraction)
                            }
                            if (featherBrush != null) {
                                drawRect(brush = featherBrush, alpha = resolvedFraction)
                            }
                            if (ambientBrush != null) {
                                drawRect(brush = ambientBrush, alpha = resolvedFraction)
                            }
                        }
                    }
                },
        ) {
            content()
            if (showBottomHairline) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .graphicsLayer {
                            alpha = resolveTopBarFrostedFraction(
                                frosted = frosted,
                                frostedFraction = readFraction(),
                            )
                        }
                        .then(
                            if (showFeather) {
                                Modifier.background(bottomSpecularHairline)
                            } else {
                                Modifier.background(colors.hairline)
                            },
                        ),
                )
            }
        }
        return
    }

    val effectiveAmbientAlpha = resolveTopBarAmbientAlpha(
        ambientTintPresent = ambientTint != null,
        ambientGlowAlpha = ambientGlowAlpha,
        frostedFraction = null,
        frosted = frosted,
    )

    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency, enabled = frosted)
    val topStatusScrim = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.44f), Color.Transparent),
        )
    }
    val ambientModifier = if (ambientTint != null && effectiveAmbientAlpha > 0.001f) {
        Modifier.ambientHeroGlow(tint = ambientTint, alpha = effectiveAmbientAlpha)
    } else {
        Modifier
    }

    val barBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth().then(ambientModifier)) {
            if (showFeather && applyStatusBarsPadding) {
                Box(modifier = Modifier.matchParentSize().background(topStatusScrim))
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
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
