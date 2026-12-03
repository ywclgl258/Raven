package com.raven.app.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun rememberAudioTint(ui: AudioWorkUiState): Color? {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val coverUrl = ui.detail?.item?.coverUrl?.takeIf { it.isNotBlank() } ?: ui.route.coverUrl
    val extractedAmbientColor = rememberRavenCoverTint(coverUrl, ui.siteId)
    val animatedAmbientTint by animateColorAsState(
        targetValue = extractedAmbientColor ?: colors.crimson,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "audioWorkTopBarAmbientTint",
    )
    return animatedAmbientTint.takeIf { extractedAmbientColor != null }
}
