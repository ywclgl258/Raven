package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import coil3.compose.LocalPlatformContext
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.extractAmbientCoverColor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun resolveRetainedCoverTint(
    active: Boolean,
    coverUrl: String,
    cachedTint: Color?,
): Color? = if (active && coverUrl.isNotBlank()) cachedTint else null

/**
 * Samples a visible cover for the ambient layer. Within the same [scopeKey] and [siteId], switching
 * between non-blank [coverUrl] values retains the last valid sampled color until the new cover
 * resolves so Hero carousels do not flash fallback crimson between pages.
 */
@Composable
fun rememberRavenCoverTint(
    coverUrl: String,
    siteId: SiteId,
    enabled: Boolean = true,
    scopeKey: Any? = Unit,
): Color? {
    val active = enabled && !LocalReduceTransparency.current && !LocalSafeCoverMode.current
    val platformContext = LocalPlatformContext.current
    val imageDecorator = LocalRavenImageRequestDecorator.current
    val fallback = LocalRavenColors.current.crimson
    var tint by remember(scopeKey, siteId, platformContext, imageDecorator, fallback) {
        mutableStateOf<Color?>(null)
    }

    LaunchedEffect(active, coverUrl, siteId, scopeKey, platformContext, imageDecorator, fallback) {
        if (!active || coverUrl.isBlank()) {
            tint = null
            return@LaunchedEffect
        }
        tint = try {
            val request = imageDecorator(
                ImageRequest.Builder(platformContext)
                    .data(coverUrl)
                    .size(64, 64)
                    .allowHardware(false),
                siteId,
            ).build()
            val loaded = platformContext.imageLoader.execute(request) as? SuccessResult
            loaded?.let {
                withContext(Dispatchers.Default) {
                    extractAmbientCoverColor(it.image.toBitmap(), fallback)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RavenLog.d("RavenCoverTint", "Cover tint unavailable: ${failure.javaClass.simpleName}")
            null
        }
    }
    return resolveRetainedCoverTint(active = active, coverUrl = coverUrl, cachedTint = tint)
}
