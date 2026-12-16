package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.NOTIF_POP_SCALE
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.tabular

/**
 * Compact numeric pill badge with a bounded [NOTIF_POP_SCALE] (`1.08f`) two-stage pop whenever
 * [count] increases, preserving [RavenTabularTextStyle] and `99+` overflow formatting.
 * Rapid count changes continue from the visible scale without a snap or an abandoned mid-pop state.
 * Renders nothing when `count <= 0`.
 */
@Composable
fun RavenPopBadge(
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    maxCount: Int = 99,
) {
    if (count <= 0) return

    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resolvedContainer = if (containerColor == Color.Unspecified) colors.crimsonFill else containerColor
    val resolvedContent = if (contentColor == Color.Unspecified) colors.onCrimsonFill else contentColor
    val popScale = remember { Animatable(1f) }
    var lastCount by remember { mutableIntStateOf(count) }

    LaunchedEffect(count, motionReduced) {
        if (motionReduced) {
            lastCount = count
            popScale.snapTo(1f)
            return@LaunchedEffect
        }
        if (count > lastCount) {
            popScale.animateTo(
                targetValue = NOTIF_POP_SCALE,
                animationSpec = tween(
                    durationMillis = 90,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 180,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        } else {
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 120,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        }
        lastCount = count
    }

    val safeMax = maxCount.coerceAtLeast(1)
    val badgeText = if (count > safeMax) "${safeMax}+" else count.toString()

    Box(
        modifier = modifier
            .graphicsLayer {
                val s = popScale.value
                scaleX = s
                scaleY = s
            }
            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .clip(CircleShape)
            .background(resolvedContainer)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = badgeText,
            style = RavenTypography.labelSmall.tabular().copy(fontWeight = FontWeight.Bold),
            color = resolvedContent,
            maxLines = 1,
            softWrap = false,
        )
    }
}
