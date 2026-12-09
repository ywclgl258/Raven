package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

/** 沉浸式 Hero 头部：居中大封面（取色光晕）+ 标题 + 统计行。 */
@Composable
internal fun AudioHeroHeader(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    ambientTint: Color?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AudioWorkCover(
            coverUrl = item?.coverUrl ?: ui.route.coverUrl,
            siteId = ui.siteId,
            title = item?.title ?: ui.route.title,
            isPlaying = isPlaying,
            onToggle = onPrimaryPlayPause,
            shape = RavenShapes.CardShape,
            glowTint = ambientTint ?: colors.crimson,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .fillMaxWidth(0.70f)
                .aspectRatio(1f),
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(10.dp))
        AudioWorkStatsRow(ui = ui, centered = true)
    }
}

internal fun LazyListScope.audioCompactHeader(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    ambientTint: Color?,
) {
    item(key = "header") {
        AudioHeroHeader(ui = ui, onPrimaryPlayPause = onPrimaryPlayPause, ambientTint = ambientTint)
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
