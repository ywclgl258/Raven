package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.tabular

/**
 * Apple HIG tabular numeric counter with a per-digit odometer (animate-ui "Sliding Number"):
 * only the digits that changed roll, upward when the value grows and downward when it shrinks,
 * on a lightly damped spring. Digit slots are keyed from the right so `9 -> 10` rolls the units
 * digit while the new tens digit joins. Snaps when [LocalMotionReduced] is enabled; accessibility
 * only ever reads the latest formatted value.
 */
@Composable
fun RavenAnimatedCounter(
    count: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = RavenTabularTextStyle,
    color: Color = LocalRavenColors.current.inkPrimary,
    formatter: (Int) -> String = { it.toString() },
) {
    val motionReduced = LocalMotionReduced.current
    val formattedCount = formatter(count)
    if (motionReduced) {
        Text(formattedCount, modifier, style = style.tabular(), color = color, maxLines = 1, softWrap = false)
        return
    }

    val tracker = remember { CounterDirectionTracker(count) }
    val direction = tracker.directionFor(count)
    val resolvedStyle = style.tabular()
    Row(
        modifier = modifier
            .animateContentSize(animationSpec = RavenMotion.interactiveSpringSpec())
            .clearAndSetSemantics { text = AnnotatedString(formattedCount) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val length = formattedCount.length
        formattedCount.forEachIndexed { index, char ->
            key(length - index) {
                if (char.isDigit()) {
                    RollingDigit(char = char, direction = direction, style = resolvedStyle, color = color)
                } else {
                    Text(char.toString(), style = resolvedStyle, color = color, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** Remembers the last value so each change knows whether digits roll up (`1`) or down (`-1`). */
internal class CounterDirectionTracker(initial: Int) {
    private var last = initial
    private var direction = 1

    fun directionFor(value: Int): Int {
        if (value != last) {
            direction = if (value > last) 1 else -1
            last = value
        }
        return direction
    }
}

@Composable
private fun RollingDigit(
    char: Char,
    direction: Int,
    style: TextStyle,
    color: Color,
) {
    val currentDirection by rememberUpdatedState(direction)
    AnimatedContent(
        targetState = char,
        contentAlignment = Alignment.Center,
        transitionSpec = {
            val dir = currentDirection
            val slide = spring(
                dampingRatio = 0.86f,
                stiffness = 520f,
                visibilityThreshold = IntOffset.VisibilityThreshold,
            )
            val fade = tween<Float>(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
            val enter = slideInVertically(slide) { it * dir } + fadeIn(fade)
            val exit = slideOutVertically(slide) { -it * dir } + fadeOut(fade)
            (enter togetherWith exit).using(SizeTransform(clip = true))
        },
        label = "ravenRollingDigit",
    ) { digit ->
        Text(digit.toString(), style = style, color = color, maxLines = 1, softWrap = false)
    }
}
