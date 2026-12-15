package com.raven.app.feature.reader

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.galleryWorkItems(
    detail: GalleryDetail,
    onOpenVideo: (MediaItem) -> Unit,
) {
    if (detail.embeddedVideos.isNotEmpty()) {
        item(key = "embedded_videos", contentType = "embedded_videos") {
            RavenHorizontalShelf(
                title = "内嵌视频",
                subtitle = "${detail.embeddedVideos.size} 个可播放视频",
                modifier = Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS),
            ) {
                items(
                    items = detail.embeddedVideos,
                    key = { "embed_${it.compositeKey}" },
                ) { video ->
                    RavenVideoCard(
                        item = video,
                        badgeText = "视频",
                        onClick = { onOpenVideo(video) },
                        modifier = Modifier.width(232.dp),
                    )
                }
            }
        }
    }
}
