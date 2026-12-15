package com.raven.app.feature.reader

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.galleryCommentItems(
    detail: GalleryDetail,
    showAllCommentsState: MutableState<Boolean>,
    layout: DiscussionLayout,
) {
    var showAllComments by showAllCommentsState
    if (detail.comments.isNotEmpty()) {
        item(key = "comments") {
            GalleryCommentsSection(
                comments = detail.comments,
                layout = layout,
                showAllComments = showAllComments,
                onExpandAllComments = { showAllComments = true },
            )
        }
    }
}

internal fun LazyListScope.galleryRelatedItems(
    uiState: GalleryDetailUiState,
    onOpenRelated: (MediaItem) -> Unit,
) {
    val relatedItems = uiState.relatedItems
    if (relatedItems.isNotEmpty()) {
        item(key = "related") {
            RavenHorizontalShelf(
                title = "相似推荐",
                subtitle = "${relatedItems.size} 部作品",
            ) {
                items(
                    items = relatedItems,
                    key = { "rel_${it.compositeKey}" },
                ) { relatedItem ->
                    RavenGalleryCard(
                        item = relatedItem,
                        onClick = { onOpenRelated(relatedItem) },
                        modifier = Modifier.width(136.dp),
                    )
                }
            }
        }
    }
}
