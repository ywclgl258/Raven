package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.SiteId

/**
 * Hook provided at app root so `:core:network` can attach per-site Coil 3 request extras
 * (e.g. `SiteId` key, Referer/User-Agent headers, partitioned cache keys) without creating
 * a circular module dependency from `:core:designsystem` to `:core:network`.
 */
val LocalRavenImageRequestDecorator =
    staticCompositionLocalOf<(ImageRequest.Builder, SiteId?) -> ImageRequest.Builder> {
        { builder, _ -> builder }
    }

/**
 * Thin Coil 3 [AsyncImage] wrapper with Dark matte placeholder, reduced-motion aware crossfade,
 * per-site [LocalRavenImageRequestDecorator] decoration, [LocalSafeCoverMode] Boss Key privacy blur,
 * and optional aspect-ratio callback.
 */
@Composable
fun RavenImage(
    url: String,
    modifier: Modifier = Modifier,
    siteId: SiteId? = null,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    crossfadeMillis: Int = RavenMotion.IMAGE_CROSSFADE_MILLIS,
    placeholderTopColor: Color = LocalRavenColors.current.surface2,
    placeholderBottomColor: Color = LocalRavenColors.current.surface1,
    showErrorIcon: Boolean = true,
    onAspectRatioResolved: ((Float) -> Unit)? = null,
    allowPrivacyBlur: Boolean = true,
    errorContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val platformContext = LocalPlatformContext.current
    val decorator = LocalRavenImageRequestDecorator.current
    val motionReduced = LocalMotionReduced.current
    val safeCoverMode = LocalSafeCoverMode.current
    val safeVisualMode = resolveSafeCoverVisualMode(
        safeCoverMode = safeCoverMode,
        allowPrivacyBlur = allowPrivacyBlur,
    )
    val currentRatioCallback by rememberUpdatedState(onAspectRatioResolved)

    val isSuccessState = remember(url, siteId) { mutableStateOf(false) }
    val isErrorState = remember(url, siteId) { mutableStateOf(false) }

    val effectiveCrossfade = if (motionReduced) 0 else crossfadeMillis.coerceAtLeast(0)
    val request = remember(platformContext, url, siteId, effectiveCrossfade, decorator) {
        val builder = ImageRequest.Builder(platformContext)
            .data(url.ifBlank { null })
            // Keep small analysis bitmaps from replacing covers while sharing the encoded disk entry.
            .memoryCacheKeyExtra("raven-display", "true")
            .precision(Precision.INEXACT)
            .crossfade(effectiveCrossfade)
        decorator(builder, siteId).build()
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .drawWithCache {
                val placeholderBrush = Brush.verticalGradient(
                    colors = listOf(placeholderTopColor, placeholderBottomColor),
                )
                onDrawBehind {
                    drawRect(brush = placeholderBrush)
                }
            },
    ) {
        RavenImageLayer(
            url = url,
            request = request,
            contentDescription = contentDescription.takeUnless { errorContent != null && isErrorState.value },
            contentScale = contentScale,
            safeVisualMode = safeVisualMode,
            isSuccess = isSuccessState,
            onState = { state -> applyRavenImageState(state, isSuccessState, isErrorState, currentRatioCallback) },
        )

        if (errorContent != null && isErrorState.value && !safeCoverMode) errorContent()

        RavenSafeCoverVeil(
            mode = safeVisualMode,
            modifier = Modifier.fillMaxSize(),
        )

        RavenImageErrorIcon(
            showErrorIcon = showErrorIcon && errorContent == null,
            safeVisualMode = safeVisualMode,
            url = url,
            isError = isErrorState,
            tint = colors.inkTertiary,
        )
    }
}

private fun applyRavenImageState(
    state: AsyncImagePainter.State,
    isSuccessState: MutableState<Boolean>,
    isErrorState: MutableState<Boolean>,
    onRatio: ((Float) -> Unit)?,
) {
    val nextSuccess = state is AsyncImagePainter.State.Success
    val nextError = state is AsyncImagePainter.State.Error
    if (nextSuccess != isSuccessState.value) isSuccessState.value = nextSuccess
    if (nextError != isErrorState.value) isErrorState.value = nextError
    if (state is AsyncImagePainter.State.Success) {
        val image = state.result.image
        if (image.width > 0 && image.height > 0) {
            onRatio?.invoke(image.width.toFloat() / image.height.toFloat())
        }
    }
}

@Composable
private fun RavenImageLayer(
    url: String,
    request: ImageRequest,
    contentDescription: String?,
    contentScale: ContentScale,
    safeVisualMode: RavenSafeCoverVisualMode,
    isSuccess: State<Boolean>,
    onState: (AsyncImagePainter.State) -> Unit,
) {
    if (url.isNotBlank()) {
        val imageBlurModifier = if (safeVisualMode == RavenSafeCoverVisualMode.NATIVE_BLUR) {
            Modifier.blur(RavenSafeCoverBlurRadius)
        } else {
            Modifier
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = contentScale,
            onState = onState,
            modifier = Modifier
                .fillMaxSize()
                .then(imageBlurModifier)
                .then(
                    if (isSuccess.value) {
                        Modifier.testTag("raven_image_ready")
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

@Composable
private fun BoxScope.RavenImageErrorIcon(
    showErrorIcon: Boolean,
    safeVisualMode: RavenSafeCoverVisualMode,
    url: String,
    isError: State<Boolean>,
    tint: Color,
) {
    if (
        showErrorIcon &&
        safeVisualMode == RavenSafeCoverVisualMode.NONE &&
        (url.isBlank() || isError.value)
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.BrokenImage,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .align(Alignment.Center)
                .size(22.dp)
                .testTag("raven_image_error"),
        )
    }
}
