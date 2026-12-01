package com.raven.app.feature.reader

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

internal fun LazyListScope.galleryWorkItems(
    detail: GalleryDetail,
    onOpenVideo: (com.raven.app.core.model.MediaItem) -> Unit,
    allTags: List<TagRef>,
    includeTags: Boolean,
    tagsBlock: @Composable (Boolean) -> Unit,
    colors: RavenExtendedColors,
) {
    if (detail.description.isNotBlank()) {
        item(key = "description") {
            RavenGroupedSection(
                title = "简介",
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Text(
                    text = detail.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }

    // Embedded Videos (e.g., Cosplaytele Cossora HLS)
    if (detail.embeddedVideos.isNotEmpty()) {
        item(key = "embedded_videos") {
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

    if (includeTags && allTags.isNotEmpty()) {
        item(key = "tags") {
            tagsBlock(false)
        }
    }
}
