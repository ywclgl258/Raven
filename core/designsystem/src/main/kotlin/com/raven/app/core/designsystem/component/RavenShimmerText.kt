package com.raven.app.core.designsystem.component

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.motion.runAmbientFrameLoopFor
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.delay

/*
 * 文字动效原语（参考 animate-ui 的 Shimmering Text）：
 * - RavenShimmerText：周期性扫光，扫光间歇不请求任何帧。
 * 动画值都在 graphicsLayer / draw 阶段读取，不触发逐帧重组；减弱动效时直接显示终态。
 */

/** Hidden sweep marker: no highlight is drawn. */
internal const val SHIMMER_SWEEP_HIDDEN: Float = -1f

/**
 * Text with a soft light band that sweeps across the glyphs every [periodMillis], tuned for
 * "in progress" copy (scanning, syncing, searching). Between sweeps no frames are requested.
 * Under reduced motion or with [enabled] false it renders as plain text.
 */
@Composable
fun RavenShimmerText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = LocalRavenColors.current.inkSecondary,
    highlightColor: Color = LocalRavenColors.current.inkPrimary,
    enabled: Boolean = true,
    periodMillis: Int = 2_400,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign = TextAlign.Unspecified,
) {
    val phase = rememberShimmerSweepPhase(enabled = enabled, periodMillis = periodMillis)
    val sweeping = enabled && !LocalMotionReduced.current
    val activeSweep by remember(sweeping, phase) {
        derivedStateOf { sweeping && phase.value >= 0f }
    }
    Text(
        text = text,
        modifier = if (activeSweep) modifier.ravenShimmerSweep(phase, highlightColor) else modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign,
    )
}

/**
 * Sweep phase in `0..1` while a highlight is crossing, [SHIMMER_SWEEP_HIDDEN] while resting.
 * Each cycle sweeps for ~55% of [periodMillis] with an ease-in-out, then sleeps on a timer.
 */
@Composable
internal fun rememberShimmerSweepPhase(enabled: Boolean, periodMillis: Int): State<Float> {
    val motionReduced = LocalMotionReduced.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val phase = remember { mutableFloatStateOf(SHIMMER_SWEEP_HIDDEN) }
    LaunchedEffect(enabled, motionReduced, periodMillis, lifecycleOwner) {
        phase.floatValue = SHIMMER_SWEEP_HIDDEN
        if (!enabled || motionReduced || periodMillis <= 0) return@LaunchedEffect
        val sweepSeconds = periodMillis * 0.55f / 1_000f
        val restMillis = (periodMillis * 0.45f).toLong()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runAmbientFrameLoopFor(sweepSeconds) { elapsed ->
                    phase.floatValue = RavenMotion.HarmonyStandardEasing.transform(elapsed / sweepSeconds)
                }
                phase.floatValue = SHIMMER_SWEEP_HIDDEN
                delay(restMillis)
            }
        }
    }
    return phase
}

/**
 * Paints a diagonal light band over already drawn content using `SrcAtop`, so only glyph pixels
 * light up. The offscreen layer isolates the blend from whatever sits behind the text.
 */
internal fun Modifier.ravenShimmerSweep(phase: State<Float>, highlight: Color): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithCache {
            val band = maxOf(size.height * 2.4f, 56.dp.toPx())
            val brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, highlight, Color.Transparent),
                start = Offset.Zero,
                end = Offset(band, size.height),
            )
            onDrawWithContent {
                drawContent()
                val p = phase.value
                if (p < 0f) return@onDrawWithContent
                val x = -band + (size.width + band * 2f) * p
                translate(left = x) {
                    drawRect(brush = brush, size = Size(band, size.height), blendMode = BlendMode.SrcAtop)
                }
            }
        }
