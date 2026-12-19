package com.raven.app.core.designsystem.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Non-linear stop positions for >= 5 stop eased gradients, avoiding OLED banding. */
val RAVEN_EASED_GRADIENT_STOPS: List<Float> = listOf(0f, 0.16f, 0.42f, 0.72f, 1f)

/** Factories for >= 5 stop eased gradients used across glass, scrims and hero bottom fades. */
object RavenEasedGradient {
    /** Resamples [palette] onto the 5 non-linear stops in [RAVEN_EASED_GRADIENT_STOPS]. */
    fun sample(palette: List<Color>): List<Color> {
        if (palette.isEmpty()) return emptyList()
        val lastIndex = palette.lastIndex
        return RAVEN_EASED_GRADIENT_STOPS.map { fraction ->
            val pos = fraction * lastIndex
            val low = pos.toInt().coerceIn(0, lastIndex)
            val high = (low + 1).coerceAtMost(lastIndex)
            lerpColor(palette[low], palette[high], pos - low)
        }
    }

    /** Builds `(stop, color)` pairs using [RAVEN_EASED_GRADIENT_STOPS]. */
    fun stops(palette: List<Color>): Array<Pair<Float, Color>> {
        val sampled = sample(palette)
        return Array(sampled.size) { index -> RAVEN_EASED_GRADIENT_STOPS[index] to sampled[index] }
    }

    fun vertical(
        palette: List<Color>,
        startY: Float = 0f,
        endY: Float = Float.POSITIVE_INFINITY,
    ): Brush = Brush.verticalGradient(colorStops = stops(palette), startY = startY, endY = endY)

    fun horizontal(
        palette: List<Color>,
        startX: Float = 0f,
        endX: Float = Float.POSITIVE_INFINITY,
    ): Brush = Brush.horizontalGradient(colorStops = stops(palette), startX = startX, endX = endX)

    fun linear(palette: List<Color>, from: Offset, to: Offset): Brush =
        Brush.linearGradient(colorStops = stops(palette), start = from, end = to)

    /** Bottom fade scrim for Hero banners/cards, fading transparent to [scrimBottom] with eased stops. */
    fun heroBottomFade(scrimTop: Color, scrimBottom: Color): Brush = vertical(
        listOf(
            scrimTop,
            scrimBottom.copy(alpha = 0.22f),
            scrimBottom.copy(alpha = 0.56f),
            scrimBottom.copy(alpha = 0.88f),
            scrimBottom,
        ),
    )

    private fun lerpColor(start: Color, end: Color, fraction: Float): Color {
        val f = fraction.coerceIn(0f, 1f)
        return Color(
            red = start.red + (end.red - start.red) * f,
            green = start.green + (end.green - start.green) * f,
            blue = start.blue + (end.blue - start.blue) * f,
            alpha = start.alpha + (end.alpha - start.alpha) * f,
        )
    }
}
