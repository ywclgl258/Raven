package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.tabular

/** A contiguous text span tagged by whether it represents a numeric token (including decimals). */
@Immutable
internal data class NumericSegment(
    val text: String,
    val isNumeric: Boolean,
)

private val NumericSegmentRegex = Regex("""\d+(\.\d+)?""")

/**
 * Splits [text] into alternating static and numeric segments so values like `"1.5 MB / 2.4 GB"`
 * keep `"1.5"` and `"2.4"` intact without bouncing decimal points during transitions.
 */
internal fun splitNumericSegments(text: String): List<NumericSegment> {
    if (text.isEmpty()) return emptyList()
    val segments = mutableListOf<NumericSegment>()
    var cursor = 0
    for (match in NumericSegmentRegex.findAll(text)) {
        val start = match.range.first
        if (start > cursor) {
            segments += NumericSegment(text = text.substring(cursor, start), isNumeric = false)
        }
        segments += NumericSegment(text = match.value, isNumeric = true)
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        segments += NumericSegment(text = text.substring(cursor), isNumeric = false)
    }
    return segments
}

/**
 * Tabular numeric readout animating only the numeric tokens (`LABEL_SWAP_MS` / `LABEL_EXIT_MS`)
 * while keeping units and separators static. Snaps instantaneously under [LocalMotionReduced].
 */
@Composable
fun RavenNumericText(
    value: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalRavenColors.current.inkPrimary,
) {
    val motionReduced = LocalMotionReduced.current
    val resolvedStyle = remember(style) { style.tabular() }
    if (motionReduced) {
        Text(text = value, modifier = modifier, style = resolvedStyle, color = color, maxLines = 1, softWrap = false)
        return
    }

    val segments = remember(value) { splitNumericSegments(value) }
    val slideOffsetPx = with(LocalDensity.current) { RavenMotion.LABEL_SWAP_SLIDE_DP.dp.roundToPx() }
    Row(
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString(value) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { index, segment ->
            key(index, segment.isNumeric) {
                if (segment.isNumeric) {
                    AnimatedContent(
                        targetState = segment.text,
                        transitionSpec = {
                            val enter = fadeIn(tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing)) +
                                slideInVertically(tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing)) { slideOffsetPx }
                            val exit = fadeOut(tween(RavenMotion.LABEL_EXIT_MS, easing = RavenMotion.HarmonyAccelerationEasing)) +
                                slideOutVertically(tween(RavenMotion.LABEL_EXIT_MS, easing = RavenMotion.HarmonyAccelerationEasing)) { -slideOffsetPx }
                            (enter togetherWith exit).using(SizeTransform(clip = true))
                        },
                        label = "ravenNumericSegment",
                    ) { token ->
                        Text(text = token, style = resolvedStyle, color = color, maxLines = 1, softWrap = false)
                    }
                } else {
                    Text(text = segment.text, style = resolvedStyle, color = color, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
