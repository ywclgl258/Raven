package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.motion.runAmbientFrameLoop
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

/**
 * Semantic tone for [RavenStatusPill].
 */
enum class RavenStatusTone {
    NEUTRAL,
    ACCENT,
    SUCCESS,
    WARNING,
    ERROR,
}

/**
 * Compact semantic status pill (e.g., download state, offline badge, HD quality, auth status).
 */
@Composable
fun RavenStatusPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    icon: ImageVector? = null,
    tabular: Boolean = true,
    pulsing: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val accent = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.inkSecondary
        RavenStatusTone.ACCENT -> colors.crimson
        RavenStatusTone.SUCCESS -> colors.success
        RavenStatusTone.WARNING -> colors.warning
        RavenStatusTone.ERROR -> colors.error
    }
    val colorSpec = if (motionReduced) {
        snap<Color>()
    } else {
        tween<Color>(
            durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        )
    }
    val animatedAccent by animateColorAsState(
        targetValue = accent,
        animationSpec = colorSpec,
        label = "ravenStatusPillAccent",
    )
    val container by animateColorAsState(
        targetValue = when (tone) {
            RavenStatusTone.NEUTRAL -> colors.surface2
            else -> accent.copy(alpha = 0.14f)
        },
        animationSpec = colorSpec,
        label = "ravenStatusPillContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = when (tone) {
            RavenStatusTone.NEUTRAL -> colors.hairline
            else -> accent.copy(alpha = 0.34f)
        },
        animationSpec = colorSpec,
        label = "ravenStatusPillBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = when (tone) {
            RavenStatusTone.NEUTRAL -> colors.inkPrimary
            else -> accent
        },
        animationSpec = colorSpec,
        label = "ravenStatusPillContent",
    )
    val pillRimModifier = if (reduceTransparency) {
        Modifier.border(0.5.dp, borderColor, RavenShapes.PillShape)
    } else {
        Modifier.border(
            width = 0.5.dp,
            brush = Brush.verticalGradient(
                colors = listOf(
                    if (tone == RavenStatusTone.NEUTRAL) colors.lightRimTop else borderColor,
                    colors.lightRimBottom,
                ),
            ),
            shape = RavenShapes.PillShape,
        )
    }

    Row(
        modifier = modifier
            .clip(RavenShapes.PillShape)
            .background(
                if (reduceTransparency) {
                    SolidColor(container)
                } else {
                    Brush.verticalGradient(
                        colors = listOf(
                            container.copy(alpha = (container.alpha + 0.05f).coerceAtMost(1f)),
                            container,
                        ),
                    )
                },
            )
            .then(pillRimModifier)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (pulsing) {
            RavenLivingBrandDot(
                size = 6.dp,
                color = animatedAccent,
            )
        } else if (icon == null && tone != RavenStatusTone.NEUTRAL) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .clip(CircleShape)
                    .background(animatedAccent),
            )
        }
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp),
            )
        }
        // Status text swaps with a short rise so 排队→下载中→已完成 reads as a change, not a jump.
        // Active pulsing states also carry a subtle periodic shimmer sweep across the glyphs.
        RavenAnimatedLabel(
            text = text,
            contentAlignment = Alignment.CenterStart,
        ) { label ->
            val labelStyle = if (tabular) RavenTabularTextStyle else MaterialTheme.typography.labelMedium
            if (pulsing) {
                RavenShimmerText(
                    text = label,
                    style = labelStyle,
                    color = contentColor,
                    highlightColor = colors.inkPrimary,
                    enabled = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = label,
                    style = labelStyle,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Centered Obsidian empty state with ambient stardust backdrop, Bloub presence, headline,
 * description, and optional CTA.
 */
@Composable
fun RavenEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.Inbox,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val isDefaultIcon = icon == Icons.Outlined.Inbox

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("raven_empty_state"),
        contentAlignment = Alignment.Center,
    ) {
        RavenAmbientBackdrop(
            modifier = Modifier.matchParentSize(),
            style = RavenAmbientBackdropStyle(
                starDensity = 0.65f,
                glowCenter = Offset(0.5f, 0.32f),
                glowRadiusFraction = 0.56f,
                glowAlpha = 0.11f,
                seed = 31L,
            ),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                RavenBloubPresence(
                    mood = BloubMood.EMPTY,
                    size = 72.dp,
                    interactive = false,
                )
                if (!isDefaultIcon) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(colors.surface2)
                            .border(
                                width = 0.75.dp,
                                color = colors.lightRimTop,
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            RavenTextReveal(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )

            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                Spacer(modifier = Modifier.height(4.dp))
                RavenPrimaryButton(
                    text = actionLabel,
                    onClick = onActionClick,
                    variant = RavenPrimaryButtonVariant.Cta,
                )
            }
        }
    }
}

/**
 * Centered Obsidian error state with high-contrast Retry CTA and optional secondary action
 * (e.g., sign-in / mirror switch).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RavenErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "加载失败",
    retryLabel: String = "重试",
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 36.dp)
            .testTag("raven_error_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RavenBloubPresence(
            mood = BloubMood.ERROR,
            size = 64.dp,
            accentColor = colors.error,
            interactive = false,
        )

        RavenTextReveal(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )

        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )

        Spacer(modifier = Modifier.height(4.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenPrimaryButton(
                text = retryLabel,
                onClick = onRetry,
                variant = RavenPrimaryButtonVariant.Cta,
                leadingIcon = Icons.Rounded.Refresh,
                modifier = Modifier.testTag("raven_error_retry"),
            )

            if (!secondaryActionLabel.isNullOrBlank() && onSecondaryActionClick != null) {
                RavenSecondaryButton(
                    text = secondaryActionLabel,
                    onClick = onSecondaryActionClick,
                )
            }
        }
    }
}

@Composable
fun rememberRavenShimmerProgress(): State<Float> {
    val motionReduced = LocalMotionReduced.current
    val progress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motionReduced) {
        if (motionReduced) {
            progress.floatValue = 0f
            return@LaunchedEffect
        }
        var elapsed = 0f
        // Linear 1.25s sweep, paced at ~60fps: a loading placeholder never needs 120Hz.
        runAmbientFrameLoop { dt ->
            elapsed = (elapsed + dt) % SHIMMER_PERIOD_SEC
            progress.floatValue = elapsed / SHIMMER_PERIOD_SEC
        }
    }
    return progress
}

private const val SHIMMER_PERIOD_SEC: Float = 1.25f

/**
 * Single shimmer placeholder block with customizable [shape], powered by `drawWithCache` to avoid
 * per-frame gradient allocations and skipped recompositions.
 */
@Composable
fun RavenSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.ControlShape,
    @Suppress("UNUSED_PARAMETER") brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    Box(
        modifier = modifier
            .clip(shape)
            // Each shimmer frame redraws only this layer instead of re-recording the parent row.
            .graphicsLayer()
            .drawWithCache {
                val bandWidth = 220.dp.toPx()
                val highlightBrush = Brush.linearGradient(
                    colors = listOf(
                        colors.shimmerBase,
                        colors.shimmerHighlight,
                        colors.shimmerBase,
                    ),
                    start = Offset.Zero,
                    end = Offset(bandWidth, size.height.coerceAtLeast(160f)),
                )
                onDrawBehind {
                    drawRect(color = colors.shimmerBase)
                    if (!motionReduced) {
                        val travel = size.width + bandWidth * 2f
                        val tx = progress.value * travel - bandWidth
                        translate(left = tx) {
                            drawRect(
                                brush = highlightBrush,
                                topLeft = Offset.Zero,
                                size = Size(bandWidth, size.height),
                            )
                        }
                    }
                }
            },
    )
}

/**
 * Shimmer placeholder matching [RavenVideoCard] geometry.
 */
@Composable
fun RavenVideoCardSkeleton(
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.CardShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(RavenFormatters.VIDEO_ASPECT_RATIO),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .height(14.dp),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.52f)
                .height(11.dp),
        )
    }
}

/**
 * Shimmer placeholder matching [RavenGalleryCard] geometry.
 */
@Composable
fun RavenGalleryCardSkeleton(
    modifier: Modifier = Modifier,
    aspectRatio: Float = RavenFormatters.DEFAULT_GALLERY_ASPECT_RATIO,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.CardShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(RavenFormatters.clampAspectRatio(aspectRatio)),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .height(13.dp),
        )
    }
}

/**
 * Shimmer placeholder matching [RavenCompactMediaRow] geometry.
 */
@Composable
fun RavenCompactRowSkeleton(
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.ControlShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .width(112.dp)
                .height(64.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenSkeletonBox(
                brush = brush,
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .height(14.dp),
            )
            RavenSkeletonBox(
                brush = brush,
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(11.dp),
            )
        }
    }
}

/**
 * Apple HIG tabular numeric counter with a per-digit odometer (animate-ui "Sliding Number"):
 * only the digits that changed roll, upward when the value grows and downward when it shrinks,
 * on a lightly damped spring. Digit slots are keyed from the right so `9 -> 10` rolls the units
 * digit while the new tens digit joins. Snaps when [LocalMotionReduced] is enabled; accessibility
 * only ever reads the latest formatted value.
 */
@Composable
fun RavenAnimatedCounter(
    count: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = RavenTabularTextStyle,
    color: Color = LocalRavenColors.current.inkPrimary,
    formatter: (Int) -> String = { it.toString() },
) {
    val motionReduced = LocalMotionReduced.current
    val formattedCount = formatter(count)
    if (motionReduced) {
        Text(formattedCount, modifier, style = style.tabular(), color = color, maxLines = 1, softWrap = false)
        return
    }

    val tracker = remember { CounterDirectionTracker(count) }
    val direction = tracker.directionFor(count)
    val resolvedStyle = style.tabular()
    Row(
        modifier = modifier
            .animateContentSize(animationSpec = RavenMotion.interactiveSpringSpec())
            .clearAndSetSemantics { text = AnnotatedString(formattedCount) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val length = formattedCount.length
        formattedCount.forEachIndexed { index, char ->
            key(length - index) {
                if (char.isDigit()) {
                    RollingDigit(char = char, direction = direction, style = resolvedStyle, color = color)
                } else {
                    Text(char.toString(), style = resolvedStyle, color = color, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** Remembers the last value so each change knows whether digits roll up (`1`) or down (`-1`). */
internal class CounterDirectionTracker(initial: Int) {
    private var last = initial
    private var direction = 1

    fun directionFor(value: Int): Int {
        if (value != last) {
            direction = if (value > last) 1 else -1
            last = value
        }
        return direction
    }
}

@Composable
private fun RollingDigit(
    char: Char,
    direction: Int,
    style: TextStyle,
    color: Color,
) {
    val currentDirection by rememberUpdatedState(direction)
    AnimatedContent(
        targetState = char,
        contentAlignment = Alignment.Center,
        transitionSpec = {
            val dir = currentDirection
            val slide = spring(
                dampingRatio = 0.86f,
                stiffness = 520f,
                visibilityThreshold = IntOffset.VisibilityThreshold,
            )
            val fade = tween<Float>(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
            val enter = slideInVertically(slide) { it * dir } + fadeIn(fade)
            val exit = slideOutVertically(slide) { -it * dir } + fadeOut(fade)
            (enter togetherWith exit).using(SizeTransform(clip = true))
        },
        label = "ravenRollingDigit",
    ) { digit ->
        Text(digit.toString(), style = style, color = color, maxLines = 1, softWrap = false)
    }
}

/**
 * Standard dark-shimmer loading skeleton stack for list/feed screens.
 */
@Composable
fun RavenLoadingSkeleton(
    modifier: Modifier = Modifier,
    rowCount: Int = 5,
    itemSpacing: Dp = 10.dp,
) {
    val progress = rememberRavenShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("raven_loading_skeleton"),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        repeat(rowCount.coerceAtLeast(1)) {
            RavenCompactRowSkeleton(progress = progress)
        }
    }
}

/**
 * Smooth Apple-style content crossfade with subtle lift scale (`0.988f -> 1f`), automatically
 * snapping cleanly when [LocalMotionReduced] is active. Key only on coarse view stages so inner
 * lazy lists retain scroll state during pagination or item updates.
 */
@Composable
fun <T> RavenContentCrossfade(
    targetState: T,
    modifier: Modifier = Modifier,
    label: String = "ravenContentCrossfade",
    content: @Composable (T) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    AnimatedContent(
        targetState = targetState,
        transitionSpec = {
            if (motionReduced) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val enter = fadeIn(
                    animationSpec = tween(
                        durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                ) + scaleIn(
                    initialScale = 0.988f,
                    animationSpec = tween(
                        durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                )
                val exit = fadeOut(
                    animationSpec = tween(
                        durationMillis = 150,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                )
                enter togetherWith exit
            }
        },
        modifier = modifier,
        label = label,
    ) { state ->
        content(state)
    }
}
