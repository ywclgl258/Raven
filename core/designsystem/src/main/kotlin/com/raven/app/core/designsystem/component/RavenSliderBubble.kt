package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import kotlin.math.roundToInt

@Composable
internal fun SliderValueBubbleOverlay(
    clampedValue: Float,
    normalizedFraction: Float,
    isRtl: Boolean,
    valueBubbleFormatter: ((Float) -> String)?,
    trackWidthPx: Float,
) {
    val visualFraction = if (isRtl) 1f - normalizedFraction else normalizedFraction
    val label = valueBubbleFormatter?.invoke(clampedValue) ?: "${(normalizedFraction * 100f).roundToInt()}%"
    SliderValueBubble(label = label, trackWidthPx = trackWidthPx, visualFraction = visualFraction)
}

@Composable
private fun SliderValueBubble(label: String, trackWidthPx: Float, visualFraction: Float) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val padPx = with(density) { SliderHorizontalPad.toPx() }
    val usable = (trackWidthPx - padPx * 2f).coerceAtLeast(1f)
    val thumbX = (padPx + usable * visualFraction).roundToInt()
    val yOffsetPx = with(density) { -30.dp.roundToPx() }
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset((thumbX - with(density) { 22.dp.roundToPx() }).coerceAtLeast(0), yOffsetPx),
        properties = PopupProperties(focusable = false),
    ) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.surface3)
                .border(0.5.dp, colors.rimHighlight, RavenShapes.PillShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall.tabular(), color = colors.inkPrimary, maxLines = 1)
        }
    }
}
