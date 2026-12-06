package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import kotlinx.coroutines.delay

/** Three-tier cinema ambient intensity budget for Raven Design System v3.1. */
enum class RavenAmbientIntensity(
    val glowAlpha: Float,
    val stardustCount: Int,
    val grainAlpha: Float,
    val shaderEnabled: Boolean,
) {
    Off(glowAlpha = 0f, stardustCount = 0, grainAlpha = 0f, shaderEnabled = false),
    Cinema(glowAlpha = 0.14f, stardustCount = 24, grainAlpha = 0.035f, shaderEnabled = true),
    Showcase(glowAlpha = 0.18f, stardustCount = 48, grainAlpha = 0.05f, shaderEnabled = true),
}

/**
 * Resolves effective [RavenAmbientIntensity]:
 * - Immediately [RavenAmbientIntensity.Off] when [LocalMotionReduced] or [LocalReduceTransparency] is active.
 * - Drops to [RavenAmbientIntensity.Off] after [dwellTimeoutMs] of continuous dwell (default 30s)
 *   to preserve OLED power and reduce sustained visual stimulation.
 */
@Composable
fun rememberRavenAmbientIntensity(
    base: RavenAmbientIntensity = RavenAmbientIntensity.Cinema,
    dwellTimeoutMs: Long = 30_000L,
): RavenAmbientIntensity {
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    if (base == RavenAmbientIntensity.Off || motionReduced || reduceTransparency) {
        return RavenAmbientIntensity.Off
    }
    var timedOut by remember(base, dwellTimeoutMs) { mutableStateOf(false) }
    LaunchedEffect(base, dwellTimeoutMs) {
        timedOut = false
        if (dwellTimeoutMs > 0L) {
            delay(dwellTimeoutMs)
            timedOut = true
        }
    }
    return if (timedOut) RavenAmbientIntensity.Off else base
}
