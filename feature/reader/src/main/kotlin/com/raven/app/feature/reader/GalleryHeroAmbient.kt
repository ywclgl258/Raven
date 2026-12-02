package com.raven.app.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.extractAmbientCoverColor
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberGalleryHeroTint(onAmbientTintResolved: ((Color) -> Unit)?, item: MediaItem): Color {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val platformContext = LocalPlatformContext.current
    val imageDecorator = LocalRavenImageRequestDecorator.current
    var extractedAmbientColor by remember(item.coverUrl, item.siteId) { mutableStateOf(colors.crimson) }
    LaunchedEffect(item.coverUrl, item.siteId, platformContext, imageDecorator) {
        if (item.coverUrl.isBlank()) {
            extractedAmbientColor = colors.crimson
            return@LaunchedEffect
        }
        val sampled = try {
            withContext(Dispatchers.IO) {
                val builder = ImageRequest.Builder(platformContext)
                    .data(item.coverUrl)
                    .size(64, 64)
                    .allowHardware(false)
                val request = imageDecorator(builder, item.siteId).build()
                val result = SingletonImageLoader.get(platformContext).execute(request)
                if (result is SuccessResult) {
                    val bmp = runCatching { result.image.toBitmap() }.getOrNull()
                    withContext(Dispatchers.Default) {
                        extractAmbientCoverColor(bmp, fallback = colors.crimson)
                    }
                } else {
                    colors.crimson
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            colors.crimson
        }
        extractedAmbientColor = sampled
    }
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
