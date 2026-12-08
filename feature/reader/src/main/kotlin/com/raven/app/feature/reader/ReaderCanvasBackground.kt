package com.raven.app.feature.reader

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.reader.ReaderEdgeColorSampler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Page edge background color. [fallback] is the palette canvas (not the app chrome) so a paper
 * palette letterboxes pages in its own tone; [sample] blends the page's edge color on top.
 */
@Composable
internal fun rememberCanvasBackground(
    key: Any,
    bitmap: Bitmap?,
    sample: Boolean,
    label: String,
    fallback: Color,
): Color {
    val fallbackArgb = fallback.toArgb()
    var sampled by remember(key, sample, fallbackArgb) { mutableStateOf(fallback) }
    LaunchedEffect(bitmap, sample, fallbackArgb) {
        sampled = if (sample && bitmap != null && !bitmap.isRecycled) {
            Color(withContext(Dispatchers.Default) { ReaderEdgeColorSampler.sampleBitmap(bitmap, fallbackArgb) })
        } else fallback
    }
    val color by animateColorAsState(
        targetValue = sampled,
        animationSpec = if (LocalMotionReduced.current) snap() else tween(durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS),
        label = label,
    )
    return color
}
