package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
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
 * 文字动效原语（参考 animate-ui 的 Shimmering Text / Sliding Text）：
 * - RavenShimmerText：周期性扫光，扫光间歇不请求任何帧。
 * - RavenSlidingText：文字变化时逐字错峰滚入滚出。
 * 动画值都在 graphicsLayer / draw 阶段读取，不触发逐帧重组；减弱动效时直接显示终态。
 */

/** Hidden sweep marker: no highlight is drawn. */
internal const val SHIMMER_SWEEP_HIDDEN: Float = -1f

internal const val SLIDING_TEXT_MAX_CHARS: Int = 32

/**
 * Per-character progress for a staggered swap. [elapsedMillis] runs from 0 to
 * `durationMillis + staggerMillis * (count - 1)`; character [index] animates in its own window.
 */
internal fun slidingCharProgress(
    elapsedMillis: Float,
    index: Int,
    durationMillis: Int,
    staggerMillis: Int,
): Float {
    if (!elapsedMillis.isFinite()) return 1f
    if (durationMillis <= 0) return 1f
    val start = index.coerceAtLeast(0) * staggerMillis.coerceAtLeast(0)
    return ((elapsedMillis - start) / durationMillis).coerceIn(0f, 1f)
}

/** Total length of a staggered swap over [charCount] characters. */
internal fun slidingTotalMillis(charCount: Int, durationMillis: Int, staggerMillis: Int): Int =
    durationMillis.coerceAtLeast(0) + staggerMillis.coerceAtLeast(0) * (charCount - 1).coerceAtLeast(0)

/** Splits by code point so surrogate pairs (emoji, rare CJK) are never torn apart. */
internal fun splitCodePoints(text: String): List<String> {
    val out = ArrayList<String>(text.length)
    var i = 0
    while (i < text.length) {
        val next = i + Character.charCount(text.codePointAt(i))
        out += text.substring(i, next)
        i = next
    }
    return out
}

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

/**
 * Label that rolls changed copy character by character: old glyphs slide up and fade out while new
 * glyphs rise from below with a small per-character stagger (animate-ui "Sliding Text").
 *
 * Best for short, low-frequency state copy ("稍后看" -> "已加入"). Strings longer than
 * [SLIDING_TEXT_MAX_CHARS], or reduced motion, fall back to an instant swap. Accessibility always
 * sees only the latest text.
 */
@Composable
fun RavenSlidingText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = LocalRavenColors.current.inkPrimary,
    durationMillis: Int = RavenMotion.LABEL_SWAP_MS,
    staggerMillis: Int = 24,
) {
    val motionReduced = LocalMotionReduced.current
    if (motionReduced || text.length > SLIDING_TEXT_MAX_CHARS) {
        Text(text = text, modifier = modifier, style = style, color = color, maxLines = 1, softWrap = false)
        return
    }

    var current by remember { mutableStateOf(text) }
    var previous by remember { mutableStateOf<String?>(null) }
    val elapsed = remember { Animatable(0f) }

    LaunchedEffect(text) {
        if (text == current) return@LaunchedEffect
        previous = current
        current = text
        val outgoing = splitCodePoints(previous.orEmpty()).size
        val incoming = splitCodePoints(text).size
        val total = slidingTotalMillis(maxOf(outgoing, incoming), durationMillis, staggerMillis)
        elapsed.snapTo(0f)
        try {
            elapsed.animateTo(total.toFloat(), tween(total, easing = LinearEasing))
        } finally {
            previous = null
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .clearAndSetSemantics { this.text = AnnotatedString(text) },
        contentAlignment = Alignment.CenterStart,
    ) {
        previous?.let { outgoing ->
            SlidingGlyphRow(
                text = outgoing,
                style = style,
                color = color,
                entering = false,
                elapsed = { elapsed.value },
                durationMillis = durationMillis,
                staggerMillis = staggerMillis,
            )
        }
        SlidingGlyphRow(
            text = current,
            style = style,
            color = color,
            // At rest `elapsed` is infinite, so the entering transform resolves to identity.
            entering = true,
            elapsed = { if (previous != null) elapsed.value else Float.MAX_VALUE },
            durationMillis = durationMillis,
            staggerMillis = staggerMillis,
        )
    }
}

@Composable
private fun SlidingGlyphRow(
    text: String,
    style: TextStyle,
    color: Color,
    entering: Boolean,
    elapsed: () -> Float,
    durationMillis: Int,
    staggerMillis: Int,
) {
    val glyphs = remember(text) { splitCodePoints(text) }
    Row {
        glyphs.forEachIndexed { index, glyph ->
            Text(
                text = glyph,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val raw = slidingCharProgress(elapsed(), index, durationMillis, staggerMillis)
                    val local = RavenMotion.HarmonyDecelerationEasing.transform(raw)
                    if (entering) {
                        translationY = (1f - local) * size.height
                        alpha = local
                    } else {
                        translationY = -local * size.height
                        alpha = 1f - local
                    }
                },
            )
        }
    }
}
