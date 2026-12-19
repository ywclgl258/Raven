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
import coil3.request.crossfade
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalMotionReduced
import com.raven.app.shared.designsystem.theme.LocalRavenColors

/**
 * Renders a site-partitioned image via Coil 3 [AsyncImage] using a static tonal `surface2`
 * placeholder instead of per-card infinite shimmer animations to keep multi-column tablet/PC
 * scrolling lock-free at 60/120 Hz.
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
    val motionReduced = LocalMotionReduced.current
    val partitionKey = remember(request.siteId, request.url) {
        ravenImageCacheKey(request.siteId, request.url)
    }
    val model = remember(context, request, partitionKey, motionReduced) {
        ImageRequest.Builder(context)
            .data(request)
            .memoryCacheKey(partitionKey)
            .diskCacheKey(partitionKey)
            .crossfade(if (motionReduced) 0 else 160)
            .build()
    }
    var loadFailed by remember(partitionKey) { mutableStateOf(false) }

    Box(modifier = modifier.background(colors.surface2)) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            contentScale = contentScale,
            colorFilter = colorFilter,
            onState = { state ->
                val failed = state is AsyncImagePainter.State.Error
                if (loadFailed != failed) loadFailed = failed
            },
            modifier = Modifier.matchParentSize(),
        )
        if (loadFailed) {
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
