package com.raven.app.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.MediaItem

@Composable
internal fun rememberGalleryHeroTint(onAmbientTintResolved: ((Color) -> Unit)?, item: MediaItem): Color {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val extractedAmbientColor = rememberRavenCoverTint(item.coverUrl, item.siteId) ?: colors.crimson
    LaunchedEffect(extractedAmbientColor, onAmbientTintResolved) {
        onAmbientTintResolved?.invoke(extractedAmbientColor)
    }
    val ambientGlowTint by animateColorAsState(
        targetValue = extractedAmbientColor,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "galleryHeroAmbientTint",
    )
    return ambientGlowTint
}
