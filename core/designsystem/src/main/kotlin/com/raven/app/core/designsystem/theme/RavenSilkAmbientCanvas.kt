package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Marks that an ancestor already rendered the ambient Silk Light-Wave canvas for this subtree. */
val LocalRavenSilkCanvasProvided = staticCompositionLocalOf { false }

private data class SilkAmbientPalette(
    val canvas: Color,
    val surface1: Color,
    val surface2: Color,
    val crimson: Color,
    val inkPrimary: Color,
)

private data class SilkBitmapKey(
    val width: Int,
    val height: Int,
    val palette: SilkAmbientPalette,
    val darkTheme: Boolean,
)

/** Process-wide 2-slot cache (dark/light at current window size) avoiding ~90ms CPU rasterization on tab switches. */
private object SilkBitmapCache {
    private val entries = ArrayDeque<Pair<SilkBitmapKey, ImageBitmap>>(2)

    @Synchronized
    fun getOrCreate(key: SilkBitmapKey, build: () -> ImageBitmap): ImageBitmap {
        entries.firstOrNull { it.first == key }?.let { return it.second }
        val created = build()
        if (entries.size >= 2) entries.removeFirst()
        entries.addLast(key to created)
        return created
    }
}

/**
 * Renders the Silk Light-Wave ambient canvas over [RavenExtendedColors.canvas] (`#09090B`):
 * - Preserves true `#09090B` dark depth in the valleys for OLED contrast and WCAG AAA ink legibility;
 * - Pre-rasterizes the multi-stop gradients and cubic Bezier crests once per size/theme change into
 *   a shared half-resolution cached texture so tab switches and 120Hz scrolling take ~0ms CPU;
 * - Deduplicates nested calls via [LocalRavenSilkCanvasProvided] and degrades cleanly under
 *   [LocalReduceTransparency].
 */
@Composable
fun Modifier.ravenSilkAmbientCanvas(
    forceForBackdropLayer: Boolean = false,
    skipWhenDelegatedTo: RavenGlassBackdropState? = null,
): Modifier {
    if (LocalRavenSilkCanvasProvided.current && !forceForBackdropLayer) return this
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    if (LocalReduceTransparency.current) return this.background(colors.canvas)
    val palette = SilkAmbientPalette(
        canvas = colors.canvas,
        surface1 = colors.surface1,
        surface2 = colors.surface2,
        crimson = colors.crimson,
        inkPrimary = colors.inkPrimary,
    )
    return this.drawSilkAmbientCanvas(palette, darkTheme, skipWhenDelegatedTo)
}

private fun Modifier.drawSilkAmbientCanvas(
    palette: SilkAmbientPalette,
    darkTheme: Boolean,
    skipWhenDelegatedTo: RavenGlassBackdropState?,
): Modifier = drawWithCache {
    val dstW = size.width.roundToInt().coerceAtLeast(1)
    val dstH = size.height.roundToInt().coerceAtLeast(1)
    val texW = (dstW * 0.5f).roundToInt().coerceIn(1, 2048)
    val texH = (dstH * 0.5f).roundToInt().coerceIn(1, 2048)
    val scale = texW.toFloat() / dstW.toFloat()
    val key = SilkBitmapKey(texW, texH, palette, darkTheme)
    val bitmap = SilkBitmapCache.getOrCreate(key) {
        ImageBitmap(texW, texH).also { target ->
            CanvasDrawScope().draw(
                density = Density(density * scale, fontScale),
                layoutDirection = layoutDirection,
                canvas = Canvas(target),
                size = Size(texW.toFloat(), texH.toFloat()),
            ) {
                rasterizeSilkAmbientLayers(palette, darkTheme)
            }
        }
    }
    val dstSize = IntSize(dstW, dstH)
    onDrawBehind {
        if (skipWhenDelegatedTo != null && skipWhenDelegatedTo.childHostClaims > 0) {
            drawRect(color = palette.canvas)
        } else {
            drawImage(image = bitmap, dstSize = dstSize, filterQuality = FilterQuality.Low)
        }
    }
}

private fun DrawScope.rasterizeSilkAmbientLayers(
    palette: SilkAmbientPalette,
    darkTheme: Boolean,
) {
    val w = size.width.coerceAtLeast(1f)
    val h = size.height.coerceAtLeast(1f)
    val maxDim = maxOf(w, h)

    val upperObsidianFold = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                palette.surface2.copy(alpha = 0.54f),
                palette.surface1.copy(alpha = 0.32f),
                Color.Transparent,
            )
        } else {
            listOf(
                palette.surface1.copy(alpha = 0.88f),
                palette.surface2.copy(alpha = 0.42f),
                Color.Transparent,
            )
        },
        center = Offset(w * 0.84f, h * 0.14f),
        radius = maxDim * 0.78f,
    )
    val lowerLeftSilkWave = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                palette.surface1.copy(alpha = 0.62f),
                Color.Transparent,
            )
        } else {
            listOf(
                palette.surface2.copy(alpha = 0.56f),
                Color.Transparent,
            )
        },
        center = Offset(w * 0.36f, h * 0.80f),
        radius = maxDim * 0.48f,
    )
    val crimsonUndertow = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                palette.crimson.copy(alpha = 0.068f),
                palette.crimson.copy(alpha = 0.024f),
                Color.Transparent,
            )
        } else {
            listOf(
                palette.crimson.copy(alpha = 0.045f),
                palette.crimson.copy(alpha = 0.015f),
                Color.Transparent,
            )
        },
        center = Offset(w * 0.76f, h * 0.18f),
        radius = maxDim * 0.62f,
    )
    val lowerCrimsonWarmth = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(palette.crimson.copy(alpha = 0.045f), Color.Transparent)
        } else {
            listOf(palette.crimson.copy(alpha = 0.030f), Color.Transparent)
        },
        center = Offset(w * 0.24f, h * 0.92f),
        radius = maxDim * 0.52f,
    )
    val ribbonPath = Path().apply {
        moveTo(w * 0.04f, h * 0.82f)
        cubicTo(w * 0.28f, h * 0.56f, w * 0.58f, h * 0.24f, w * 1.12f, h * 0.07f)
        lineTo(w * 1.12f, h * 0.44f)
        cubicTo(w * 0.68f, h * 0.52f, w * 0.38f, h * 0.78f, w * 0.04f, h * 1.02f)
        close()
    }
    val ribbonFill = Brush.linearGradient(
        colorStops = if (darkTheme) {
            arrayOf(
                0f to Color.Transparent,
                0.22f to palette.surface1.copy(alpha = 0.24f),
                0.56f to palette.surface2.copy(alpha = 0.30f),
                1f to palette.crimson.copy(alpha = 0.032f),
            )
        } else {
            arrayOf(
                0f to Color.Transparent,
                0.48f to palette.surface1.copy(alpha = 0.64f),
                1f to palette.crimson.copy(alpha = 0.022f),
            )
        },
        start = Offset(w * 0.04f, h * 0.78f),
        end = Offset(w * 0.92f, h * 0.16f),
    )
    val primaryCrestPath = Path().apply {
        moveTo(w * 0.06f, h * 0.80f)
        cubicTo(w * 0.30f, h * 0.54f, w * 0.58f, h * 0.22f, w * 1.08f, h * 0.06f)
    }
    val secondaryCrestPath = Path().apply {
        moveTo(w * 0.06f, h * 0.98f)
        cubicTo(w * 0.44f, h * 0.78f, w * 0.76f, h * 0.56f, w * 1.10f, h * 0.36f)
    }
    val crestGlowBrush = Brush.linearGradient(
        colors = if (darkTheme) {
            listOf(
                Color.Transparent,
                palette.inkPrimary.copy(alpha = 0.065f),
                palette.crimson.copy(alpha = 0.055f),
                palette.inkPrimary.copy(alpha = 0.045f),
                Color.Transparent,
            )
        } else {
            listOf(
                Color.Transparent,
                palette.surface1.copy(alpha = 0.85f),
                palette.crimson.copy(alpha = 0.045f),
                Color.Transparent,
            )
        },
        start = Offset(0f, h * 0.78f),
        end = Offset(w, h * 0.06f),
    )
    val crestHaloStroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
    val crestCoreStroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)

    drawRect(color = palette.canvas)
    drawRect(brush = upperObsidianFold)
    drawRect(brush = lowerLeftSilkWave)
    drawRect(brush = crimsonUndertow)
    drawRect(brush = lowerCrimsonWarmth)
    drawPath(path = ribbonPath, brush = ribbonFill)
    drawPath(path = primaryCrestPath, brush = crestGlowBrush, alpha = 0.24f, style = crestHaloStroke)
    drawPath(path = primaryCrestPath, brush = crestGlowBrush, style = crestCoreStroke)
    drawPath(path = secondaryCrestPath, brush = crestGlowBrush, alpha = 0.50f, style = crestCoreStroke)
}
