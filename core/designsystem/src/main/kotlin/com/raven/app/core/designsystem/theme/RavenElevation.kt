package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
    RavenElevationLevel.Content -> if (darkTheme) 0.dp else 2.dp
    RavenElevationLevel.Control -> 7.dp
    RavenElevationLevel.Chrome -> 20.dp
    RavenElevationLevel.Overlay -> 26.dp
    RavenElevationLevel.Modal -> 34.dp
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
    drawRim: Boolean = true,
): Modifier {
    val spec = resolveRavenShadowSpec(level, darkTheme)
    val shadowDp = hardwareShadowDpFor(level, darkTheme)
    val effectiveRimAlpha = if (drawRim) spec.rimHighlightAlpha else 0f
    if (shadowDp <= 0.dp && effectiveRimAlpha <= 0f && !reduceTransparency) return this

    if (reduceTransparency) {
        if (!drawRim) return this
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
        // Use analytical Outline.Rounded for HWUI shadow casting (zero CPU path-shadow triangulation).
        val shadowShape = RoundedCornerShape(cornerRadius)
        val baseAmbient = spec.ambientAlpha.takeIf { it > 0f } ?: spec.contactAlpha
        val ambientColor = Color.Black.copy(alpha = (baseAmbient * if (darkTheme) 1.65f else 1.15f).coerceIn(0f, 0.72f))
        val spotColor = Color.Black.copy(alpha = (spec.contactAlpha * if (darkTheme) 1.95f else 1.25f).coerceIn(0f, 0.82f))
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

    if (effectiveRimAlpha <= 0f) return this.then(shadowModifier)

    return this
        .then(shadowModifier)
        .drawWithCache {
            val strokePx = 0.65.dp.toPx()
            val half = strokePx * 0.5f
            val radius = (cornerRadius.toPx() - half).coerceIn(0f, size.minDimension * 0.5f)
            val arcSize = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f))
            val topSpecularArc = Brush.verticalGradient(
                0f to Color.White.copy(alpha = effectiveRimAlpha * 0.52f),
                0.28f to Color.White.copy(alpha = effectiveRimAlpha * 0.10f),
                0.52f to Color.Transparent,
            )
            onDrawWithContent {
                drawContent()
                if (arcSize.width > 0f && arcSize.height > 0f) {
                    drawRoundRect(
                        brush = topSpecularArc,
                        topLeft = Offset(half, half),
                        size = arcSize,
                        cornerRadius = CornerRadius(radius, radius),
                        style = Stroke(strokePx),
                    )
                }
            }
        }
}
