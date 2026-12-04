package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef


internal fun LazyListScope.galleryWorkItems(
    detail: GalleryDetail,
    onOpenVideo: (MediaItem) -> Unit,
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
                var expanded by remember(detail.description) { mutableStateOf(false) }
                var canExpand by remember(detail.description) { mutableStateOf(false) }
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = detail.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                        maxLines = if (expanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) canExpand = it.hasVisualOverflow },
                    )
                    if (expanded || canExpand) {
                        RavenCompactActionPill(
                            text = if (expanded) "收起" else "展开全部",
                            onClick = { expanded = !expanded },
                        )
                    }
                }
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
