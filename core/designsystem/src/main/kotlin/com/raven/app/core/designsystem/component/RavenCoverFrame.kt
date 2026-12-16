package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.SiteId

val SiteId.usesPosterCover: Boolean get() = this in SiteId.ANIME_SITES

fun SiteId.shelfCoverWidth(videoWidth: Dp): Dp = if (usesPosterCover) 142.dp else videoWidth

/** Use a movie poster placeholder only until the image loader knows the artwork's actual size. */
@Composable
fun RavenCoverFrame(
    siteId: SiteId,
    url: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    coverAspectRatio: Float? = null,
    defaultRatio: Float = RavenFormatters.VIDEO_ASPECT_RATIO,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val measured = if (siteId.usesPosterCover) remember(siteId, url) { mutableFloatStateOf(0f) } else null
    val ratio = if (measured == null) defaultRatio else RavenFormatters.clampAspectRatio(
        measured.floatValue.takeIf { it > 0f } ?: coverAspectRatio,
        defaultRatio = RavenFormatters.POSTER_ASPECT_RATIO,
    )
    Box(modifier.aspectRatio(ratio)) {
        // Two sites can share an image URL, even when their cover layouts differ.
        key(siteId, url) {
            RavenImage(
                url = url,
                siteId = siteId,
                contentDescription = contentDescription,
                contentScale = if (measured == null) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onAspectRatioResolved = measured?.let { state -> { value -> state.floatValue = value } },
            )
        }
        overlay()
    }
}
