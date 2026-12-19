package com.raven.app.shared.browse.image

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.component.RavenShimmerBox
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors

/**
 * Renders a site-partitioned image via Coil 3 [AsyncImage], displaying [RavenShimmerBox] while
 * loading and a quiet themed fallback icon on decode/network failure.
 */
@Composable
fun RavenSiteCoverImage(
    request: RavenSiteImageRequest,
    contentDescription: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    colorFilter: ColorFilter? = null,
) {
    val context = LocalPlatformContext.current
    val colors = LocalRavenColors.current
    val partitionKey = remember(request.siteId, request.url) {
        ravenImageCacheKey(request.siteId, request.url)
    }
    val model = remember(context, request, partitionKey) {
        ImageRequest.Builder(context)
            .data(request)
            .memoryCacheKey(partitionKey)
            .diskCacheKey(partitionKey)
            .build()
    }
    var loadState by remember(partitionKey) { mutableStateOf(CoverLoadState.LOADING) }

    Box(modifier = modifier) {
        if (loadState == CoverLoadState.LOADING) {
            RavenShimmerBox(modifier = Modifier.matchParentSize())
        }
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            contentScale = contentScale,
            colorFilter = colorFilter,
            onState = { state ->
                loadState = when (state) {
                    is AsyncImagePainter.State.Success -> CoverLoadState.READY
                    is AsyncImagePainter.State.Error -> CoverLoadState.ERROR
                    else -> CoverLoadState.LOADING
                }
            },
            modifier = Modifier.matchParentSize(),
        )
        if (loadState == CoverLoadState.ERROR) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(colors.surface2),
                contentAlignment = Alignment.Center,
            ) {
                RavenIcon(
                    imageVector = RavenIcons.Photo,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    size = 24.dp,
                )
            }
        }
    }
}

private enum class CoverLoadState {
    LOADING,
    READY,
    ERROR,
}
