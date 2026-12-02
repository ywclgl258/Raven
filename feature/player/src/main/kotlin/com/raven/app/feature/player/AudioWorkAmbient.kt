package com.raven.app.feature.player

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
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberAudioTint(ui: AudioWorkUiState): Color? {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val coverUrl = ui.detail?.item?.coverUrl?.takeIf { it.isNotBlank() } ?: ui.route.coverUrl
    val extractedAmbientColor = rememberAudioCoverAmbientColor(
        coverUrl = coverUrl,
        siteId = ui.siteId,
        fallback = colors.crimson,
    )
    val animatedAmbientTint by animateColorAsState(
        targetValue = extractedAmbientColor ?: colors.crimson,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "audioWorkTopBarAmbientTint",
    )
    val effectiveAmbientTint = if (extractedAmbientColor != null) animatedAmbientTint else null
    return effectiveAmbientTint
}

/**
 * Samples a small cover bitmap off the main thread and extracts the ambient hero tint.
 * Returns `null` until a colour is available (blank cover, load failure, or still sampling).
 */
@Composable
private fun rememberAudioCoverAmbientColor(
    coverUrl: String,
    siteId: SiteId,
    fallback: Color,
): Color? {
    val platformContext = LocalPlatformContext.current
    val imageDecorator = LocalRavenImageRequestDecorator.current
    var extractedAmbientColor by remember(coverUrl, siteId) { mutableStateOf<Color?>(null) }
    LaunchedEffect(coverUrl, siteId, platformContext, imageDecorator) {
        if (coverUrl.isBlank()) {
            extractedAmbientColor = null
            return@LaunchedEffect
        }
        val sampled = try {
            withContext(Dispatchers.IO) {
                val builder = ImageRequest.Builder(platformContext)
                    .data(coverUrl)
                    .size(64, 64)
                    .allowHardware(false)
                val request = imageDecorator(builder, siteId).build()
                val result = SingletonImageLoader.get(platformContext).execute(request)
                if (result is SuccessResult) {
                    val bmp = runCatching { result.image.toBitmap() }.getOrNull()
                    withContext(Dispatchers.Default) {
                        extractAmbientCoverColor(bmp, fallback = fallback)
                    }
                } else {
                    null
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        extractedAmbientColor = sampled
    }
    return extractedAmbientColor
}
