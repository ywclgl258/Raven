package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

internal fun LazyListScope.audioCompactHeader(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    item: MediaItem?,
    isPlaying: Boolean,
) {
    item(key = "header") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            AudioWorkCover(
                coverUrl = item?.coverUrl ?: ui.route.coverUrl,
                siteId = ui.siteId,
                title = item?.title ?: ui.route.title,
                isPlaying = isPlaying,
                onToggle = onPrimaryPlayPause,
                compactBadge = true,
                modifier = Modifier.size(104.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalRavenColors.current.inkPrimary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                AudioWorkStatsRow(ui = ui)
            }
        }
    }
}

internal fun LazyListScope.audioCompactMetadata(
    ui: AudioWorkUiState,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    item: MediaItem?,
    tags: List<TagRef>,
) {
    if (tags.isNotEmpty()) {
        item(key = "tags") {
            ExpandableTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
    ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
        item(key = "description") {
            AudioWorkDescription(description)
        }
    }
    ui.detail?.comments?.takeIf { it.isNotEmpty() }?.let { comments ->
        item(key = "comments") {
            AudioCommentsSection(comments = comments)
        }
    }
    ui.detail?.related?.takeIf { it.isNotEmpty() }?.let { related ->
        item(key = "related") {
            AudioRelatedRow(items = related, onOpen = onOpenMedia)
        }
    }
}
