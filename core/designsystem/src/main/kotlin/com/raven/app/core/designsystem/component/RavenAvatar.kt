package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.SiteId
import java.util.Locale

/** Canonical circular avatar size scale (`24 / 32 / 40 / 56dp`). */
enum class RavenAvatarSize(val dp: Dp) {
    XS(24.dp),
    SM(32.dp),
    MD(40.dp),
    LG(56.dp),
}

/** Extracts the first non-blank character uppercased for avatar initial fallback, or `"?"`. */
fun resolveAvatarInitial(name: String): String =
    name.firstOrNull { !it.isWhitespace() }?.toString()?.uppercase(Locale.ROOT) ?: "?"

/**
 * Circular avatar with `Surface3` + `InkPrimary` initial fallback when [imageUrl] is blank or
 * fails to load.
 */
@Composable
fun RavenAvatar(
    name: String,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    siteId: String = "",
    size: RavenAvatarSize = RavenAvatarSize.MD,
) {
    val colors = LocalRavenColors.current
    val platformContext = LocalPlatformContext.current
    val decorator = LocalRavenImageRequestDecorator.current
    val motionReduced = LocalMotionReduced.current
    val initial = remember(name) { resolveAvatarInitial(name) }
    val resolvedSiteId = remember(siteId) { siteId.takeIf { it.isNotBlank() }?.let(SiteId::of) }
    var loadFailed by remember(imageUrl, siteId) { mutableStateOf(false) }

    val labelStyle = when (size) {
        RavenAvatarSize.XS -> MaterialTheme.typography.labelSmall
        RavenAvatarSize.SM -> MaterialTheme.typography.labelMedium
        RavenAvatarSize.MD -> MaterialTheme.typography.titleSmall
        RavenAvatarSize.LG -> MaterialTheme.typography.titleLarge
    }.copy(fontWeight = FontWeight.SemiBold)

    Box(
        modifier = modifier
            .requiredSize(size.dp)
            .clip(CircleShape)
            .background(colors.surface3)
            .border(0.5.dp, colors.hairline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = initial, style = labelStyle, color = colors.inkPrimary, maxLines = 1)
        if (!imageUrl.isNullOrBlank() && !loadFailed) {
            val crossfade = if (motionReduced) 0 else RavenMotion.IMAGE_CROSSFADE_MILLIS
            val request = remember(platformContext, imageUrl, resolvedSiteId, crossfade, decorator) {
                val builder = ImageRequest.Builder(platformContext).data(imageUrl).crossfade(crossfade)
                decorator(builder, resolvedSiteId).build()
            }
            AsyncImage(
                model = request,
                contentDescription = name.ifBlank { null },
                contentScale = ContentScale.Crop,
                onState = { state ->
                    if (state is AsyncImagePainter.State.Error) loadFailed = true
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
