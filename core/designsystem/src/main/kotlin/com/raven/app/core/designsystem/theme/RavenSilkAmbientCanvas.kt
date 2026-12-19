package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

// Dark Obsidian Silk Light-Wave palette (lives in /theme/ per RavenDesignSystemRulesTest).
private val SilkMidnightSapphire = Color(0xFF15223E)
private val SilkSlateIndigo = Color(0xFF1B2B4B)
private val SilkDeepOcean = Color(0xFF11192E)
private val SilkObsidianCrimson = Color(0xFF2C131F)
private val SilkCrestSpecular = Color(0xFF9AB8F5)

private val LightSilkAzure = Color(0xFFD9E5FA)
private val LightSilkPearl = Color(0xFFEAF0FD)
private val LightSilkRose = Color(0xFFF6E3E8)

/**
 * Renders the Dark Obsidian Silk Light-Wave ambient canvas over [RavenExtendedColors.canvas] (`#09090B`):
 * - Preserves true `#09090B` obsidian depth in the valleys for OLED contrast and WCAG AAA ink legibility;
 * - Adds sweeping satin silk light folds and delicate diagonal specular ridges (inspired by WWDC
 *   Liquid Glass `Glass Hours`) so floating drop shadows detach into 3D space and live AGSL spherical
 *   glass lenses have real light contours to bend and magnify on every screen;
 * - Zero frame loop (`drawWithCache` static GPU commands) and automatic solid-canvas fallback under
 *   [LocalReduceTransparency].
 */
@Composable
fun Modifier.ravenSilkAmbientCanvas(
    @Suppress("UNUSED_PARAMETER") forceForBackdropLayer: Boolean = false,
): Modifier {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    if (LocalReduceTransparency.current) return this.background(colors.canvas)
    return this.drawSilkAmbientCanvas(colors.canvas, colors.crimson, darkTheme)
}

private fun Modifier.drawSilkAmbientCanvas(
    canvasColor: Color,
    crimsonColor: Color,
    darkTheme: Boolean,
): Modifier = drawWithCache {
    val w = size.width.coerceAtLeast(1f)
    val h = size.height.coerceAtLeast(1f)
    val maxDim = maxOf(w, h)

    val upperSapphireFold = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                SilkSlateIndigo.copy(alpha = 0.62f),
                SilkMidnightSapphire.copy(alpha = 0.34f),
                Color.Transparent,
            )
        } else {
            listOf(LightSilkAzure.copy(alpha = 0.64f), LightSilkPearl.copy(alpha = 0.28f), Color.Transparent)
        },
        center = Offset(w * 0.84f, h * 0.14f),
        radius = maxDim * 0.78f,
    )

    val lowerLeftSilkWave = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                SilkMidnightSapphire.copy(alpha = 0.50f),
                SilkDeepOcean.copy(alpha = 0.24f),
                Color.Transparent,
            )
        } else {
            listOf(LightSilkPearl.copy(alpha = 0.68f), Color.Transparent)
        },
        center = Offset(w * 0.44f, h * 0.78f),
        radius = maxDim * 0.42f,
    )

    val crimsonUndertow = Brush.radialGradient(
        colors = if (darkTheme) {
            listOf(
                SilkObsidianCrimson.copy(alpha = 0.44f),
                crimsonColor.copy(alpha = 0.055f),
                Color.Transparent,
            )
        } else {
            listOf(LightSilkRose.copy(alpha = 0.42f), Color.Transparent)
        },
        center = Offset(w * 0.54f, h * 0.94f),
        radius = maxDim * 0.60f,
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
                0.18f to SilkMidnightSapphire.copy(alpha = 0.18f),
                0.55f to SilkSlateIndigo.copy(alpha = 0.34f),
                1f to SilkMidnightSapphire.copy(alpha = 0.14f),
            )
        } else {
            arrayOf(0f to Color.Transparent, 0.45f to LightSilkAzure.copy(alpha = 0.38f), 1f to Color.Transparent)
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
                SilkCrestSpecular.copy(alpha = 0.13f),
                Color.White.copy(alpha = 0.10f),
                SilkCrestSpecular.copy(alpha = 0.07f),
                Color.Transparent,
            )
        } else {
            listOf(Color.Transparent, Color.White.copy(alpha = 0.75f), Color.Transparent)
        },
        start = Offset(0f, h * 0.78f),
        end = Offset(w, h * 0.06f),
    )
    val crestHaloStroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
    val crestCoreStroke = Stroke(width = 1.35.dp.toPx(), cap = StrokeCap.Round)

    onDrawBehind {
        drawRect(color = canvasColor)
        drawRect(brush = upperSapphireFold)
        drawRect(brush = lowerLeftSilkWave)
        drawRect(brush = crimsonUndertow)
        drawPath(path = ribbonPath, brush = ribbonFill)
        drawPath(path = primaryCrestPath, brush = crestGlowBrush, alpha = 0.28f, style = crestHaloStroke)
        drawPath(path = primaryCrestPath, brush = crestGlowBrush, style = crestCoreStroke)
        drawPath(path = secondaryCrestPath, brush = crestGlowBrush, alpha = 0.58f, style = crestCoreStroke)
    }
}
