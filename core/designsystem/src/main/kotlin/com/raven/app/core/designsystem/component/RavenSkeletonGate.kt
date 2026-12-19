package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/** v4.0 skeleton anti-flash gate: skeletons stay hidden for ~200ms so <300ms loads never flash. */
const val RAVEN_SKELETON_DELAY_MS: Long = 200L

/** Pure predicate for the skeleton gate so the timing contract stays unit-testable. */
fun shouldRevealSkeleton(elapsedMs: Long, delayMs: Long = RAVEN_SKELETON_DELAY_MS): Boolean =
    elapsedMs >= delayMs

/** True once the anti-flash delay elapsed since the skeleton first appeared. */
@Composable
fun rememberRavenSkeletonVisible(delayMillis: Long = RAVEN_SKELETON_DELAY_MS): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(delayMillis) {
        if (delayMillis <= 0L) visible = true else {
            delay(delayMillis)
            visible = true
        }
    }
    return visible
}

/**
 * Keeps a skeleton container invisible until the anti-flash delay elapsed, while preserving its
 * layout footprint so a fast load swaps straight to content without any geometry jump.
 */
@Composable
fun Modifier.ravenSkeletonGate(delayMillis: Long = RAVEN_SKELETON_DELAY_MS): Modifier {
    val visible = rememberRavenSkeletonVisible(delayMillis)
    return this.graphicsLayer { alpha = if (visible) 1f else 0f }
}
