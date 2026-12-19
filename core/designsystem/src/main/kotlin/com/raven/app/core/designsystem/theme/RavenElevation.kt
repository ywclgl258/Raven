package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** v4.0 five-level elevation system for Raven surfaces and chrome. */
enum class RavenElevationLevel { Content, Control, Chrome, Overlay, Modal }

/** Layered shadow profile resolved by [resolveRavenShadowSpec]. */
data class RavenShadowSpec(
    val contactYDp: Dp,
    val contactBlurDp: Dp,
    val contactAlpha: Float,
    val ambientYDp: Dp,
    val ambientBlurDp: Dp,
    val ambientAlpha: Float,
    val rimHighlightAlpha: Float,
)

/** Single source of truth for the five elevation levels (dark and light variants). */
fun resolveRavenShadowSpec(level: RavenElevationLevel, darkTheme: Boolean): RavenShadowSpec {
    if (!darkTheme) {
        return when (level) {
            RavenElevationLevel.Content -> RavenShadowSpec(1.dp, 2.dp, 0.06f, 0.dp, 0.dp, 0f, 0f)
            RavenElevationLevel.Control -> RavenShadowSpec(1.dp, 4.dp, 0.08f, 0.dp, 0.dp, 0f, 0f)
            RavenElevationLevel.Chrome -> RavenShadowSpec(2.dp, 4.dp, 0.10f, 8.dp, 20.dp, 0.08f, 0.34f)
            RavenElevationLevel.Overlay -> RavenShadowSpec(4.dp, 8.dp, 0.12f, 14.dp, 28.dp, 0.10f, 0.34f)
            RavenElevationLevel.Modal -> RavenShadowSpec(18.dp, 36.dp, 0.16f, 0.dp, 0.dp, 0f, 0.26f)
        }
    }
    return when (level) {
        RavenElevationLevel.Content -> RavenShadowSpec(0.dp, 0.dp, 0f, 0.dp, 0.dp, 0f, 0f)
        RavenElevationLevel.Control -> RavenShadowSpec(1.dp, 4.dp, 0.16f, 0.dp, 0.dp, 0f, 0f)
        RavenElevationLevel.Chrome -> RavenShadowSpec(2.dp, 4.dp, 0.20f, 8.dp, 20.dp, 0.18f, 0.36f)
        RavenElevationLevel.Overlay -> RavenShadowSpec(4.dp, 8.dp, 0.24f, 14.dp, 28.dp, 0.22f, 0.36f)
        RavenElevationLevel.Modal -> RavenShadowSpec(18.dp, 36.dp, 0.32f, 0.dp, 0.dp, 0f, 0.28f)
    }
}

private fun hardwareShadowDpFor(level: RavenElevationLevel, darkTheme: Boolean): Dp = when (level) {
    RavenElevationLevel.Content -> if (darkTheme) 0.dp else 1.5.dp
    RavenElevationLevel.Control -> 3.dp
    RavenElevationLevel.Chrome -> 12.dp
    RavenElevationLevel.Overlay -> 16.dp
    RavenElevationLevel.Modal -> 24.dp
}

/**
 * Applies hardware-accelerated HWUI elevation shadow (zero offscreen BlurMaskFilter allocations)
 * plus a crisp foreground `1px` diagonal-lit Liquid Glass specular top rim.
 * Degrades cleanly to a `1dp` solid outline under [LocalReduceTransparency].
 */
@Composable
fun Modifier.ravenElevation(
    level: RavenElevationLevel,
    cornerRadius: Dp = RavenShapes.CardRadius,
    darkTheme: Boolean = LocalRavenDarkTheme.current,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    rimColor: Color = LocalRavenColors.current.outlineSubtle,
): Modifier {
    val spec = resolveRavenShadowSpec(level, darkTheme)
    val shadowDp = hardwareShadowDpFor(level, darkTheme)
    if (shadowDp <= 0.dp && spec.rimHighlightAlpha <= 0f) return this

    if (reduceTransparency) {
        return this.drawWithCache {
            val strokePx = 1.dp.toPx()
            val half = strokePx * 0.5f
            val radius = cornerRadius.toPx().coerceIn(0f, size.minDimension * 0.5f)
            val outlineSize = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f))
            onDrawWithContent {
                drawContent()
                drawRoundRect(
                    color = rimColor,
                    topLeft = Offset(half, half),
                    size = outlineSize,
                    cornerRadius = CornerRadius(radius),
                    style = Stroke(strokePx),
                )
            }
        }
    }

    val shadowModifier = if (shadowDp > 0.dp) {
        val shadowShape = RoundedCornerShape(cornerRadius)
        val ambientColor = Color.Black.copy(alpha = (spec.ambientAlpha.takeIf { it > 0f } ?: spec.contactAlpha).coerceIn(0f, 0.55f))
        val spotColor = Color.Black.copy(alpha = (spec.contactAlpha * 1.4f).coerceIn(0f, 0.72f))
        Modifier.graphicsLayer {
            shadowElevation = shadowDp.toPx()
            shape = shadowShape
            clip = false
            ambientShadowColor = ambientColor
            spotShadowColor = spotColor
        }
    } else {
        Modifier
    }

    if (spec.rimHighlightAlpha <= 0f) return this.then(shadowModifier)

    return this
        .then(shadowModifier)
        .drawWithCache {
            val radius = cornerRadius.toPx().coerceIn(0f, size.minDimension * 0.5f)
            val clipRoundPath = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius)))
            }
            val topSpecularBrush = Brush.horizontalGradient(
                0f to Color.White.copy(alpha = spec.rimHighlightAlpha * 0.22f),
                0.18f to Color.White.copy(alpha = spec.rimHighlightAlpha * 0.85f),
                0.5f to Color.White.copy(alpha = spec.rimHighlightAlpha),
                0.82f to Color.White.copy(alpha = spec.rimHighlightAlpha * 0.72f),
                1f to Color.White.copy(alpha = spec.rimHighlightAlpha * 0.16f),
            )
            onDrawWithContent {
                drawContent()
                clipPath(clipRoundPath) {
                    drawRect(brush = topSpecularBrush, topLeft = Offset.Zero, size = Size(size.width, 1.25f))
                }
            }
        }
}
