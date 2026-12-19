package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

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

private val StatusPillDefaultIcons: Map<RavenStatusTone, () -> ImageVector> = mapOf(
    RavenStatusTone.SUCCESS to { RavenIcons.Outlined.CheckCircle },
    RavenStatusTone.WARNING to { RavenIcons.Outlined.WarningAmber },
    RavenStatusTone.ERROR to { RavenIcons.Outlined.ErrorOutline },
)

/**
 * Default semantic prefix icon for colorblind dual-channel [RavenStatusPill] status tones.
 *
 * Brand [RavenStatusTone.ACCENT] is contextual (account name, active filter summary, rank badge,
 * "hot" label …), so it never injects an icon on its own: callers that want a flame or any other
 * glyph opt in through the `icon` parameter. That also keeps the `pulsing` breathing dot reachable
 * for ACCENT pills instead of being short-circuited by a forced icon.
 */
internal fun defaultStatusPillIcon(tone: RavenStatusTone): ImageVector? =
    StatusPillDefaultIcons[tone]?.invoke()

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
        tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val animatedAccentState = animateColorAsState(accent, colorSpec, label = "ravenStatusPillAccent")
    val resolvedContainer = when {
        tone == RavenStatusTone.NEUTRAL -> if (reduceTransparency) colors.surface2 else colors.surface2.copy(alpha = 0.90f)
        reduceTransparency -> accent.copy(alpha = 0.18f).compositeOver(colors.surface1)
        else -> accent.copy(alpha = 0.20f).compositeOver(colors.surface1.copy(alpha = 0.88f))
    }
    val containerState = animateColorAsState(resolvedContainer, colorSpec, label = "ravenStatusPillContainer")
    val borderColorState = animateColorAsState(
        if (tone == RavenStatusTone.NEUTRAL) colors.hairline else accent.copy(alpha = 0.38f),
        colorSpec,
        label = "ravenStatusPillBorder",
    )
    val contentTarget = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.inkPrimary
        RavenStatusTone.ACCENT -> colors.crimsonText
        else -> accent
    }
    val contentColorState = animateColorAsState(contentTarget, colorSpec, label = "ravenStatusPillContent")

    StatusPillSurface(
        text = text,
        tone = tone,
        icon = icon,
        tabular = tabular,
        pulsing = pulsing,
        animatedAccentState = animatedAccentState,
        containerState = containerState,
        borderColorState = borderColorState,
        contentColorState = contentColorState,
        reduceTransparency = reduceTransparency,
        modifier = modifier,
    )
}

@Composable
private fun StatusPillSurface(
    text: String,
    tone: RavenStatusTone,
    icon: ImageVector?,
    tabular: Boolean,
    pulsing: Boolean,
    animatedAccentState: State<Color>,
    containerState: State<Color>,
    borderColorState: State<Color>,
    contentColorState: State<Color>,
    modifier: Modifier,
    reduceTransparency: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .clip(RavenShapes.PillShape)
            .drawWithCache {
                val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                val strokePx = 0.5.dp.toPx()
                onDrawBehind {
                    val bg = containerState.value
                    if (reduceTransparency) {
                        drawRoundRect(color = bg, cornerRadius = corner)
                        drawRoundRect(color = borderColorState.value, cornerRadius = corner, style = Stroke(strokePx))
                    } else {
                        val topBg = bg.copy(alpha = (bg.alpha + 0.05f).coerceAtMost(1f))
                        drawRoundRect(brush = Brush.verticalGradient(listOf(topBg, bg)), cornerRadius = corner)
                        val topRim = if (tone == RavenStatusTone.NEUTRAL) colors.lightRimTop else borderColorState.value
                        drawRoundRect(
                            brush = Brush.verticalGradient(listOf(topRim, colors.lightRimBottom)),
                            cornerRadius = corner,
                            style = Stroke(strokePx),
                        )
                    }
                }
            }
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        StatusPillContent(
            text = text,
            tone = tone,
            icon = icon,
            tabular = tabular,
            pulsing = pulsing,
            animatedAccentState = animatedAccentState,
            contentColor = contentColorState.value,
        )
    }
}

@Composable
private fun StatusPillContent(
    text: String,
    tone: RavenStatusTone,
    icon: ImageVector?,
    tabular: Boolean,
    pulsing: Boolean,
    animatedAccentState: State<Color>,
    contentColor: Color,
) {
    val colors = LocalRavenColors.current
    val resolvedIcon = icon ?: defaultStatusPillIcon(tone)
    if (resolvedIcon != null) {
        Icon(
            imageVector = resolvedIcon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(14.dp),
        )
    } else if (pulsing) {
        RavenLivingBrandDot(
            size = 6.dp,
            color = animatedAccentState.value,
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
