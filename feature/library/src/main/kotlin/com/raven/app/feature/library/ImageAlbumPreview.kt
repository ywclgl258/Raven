package com.raven.app.feature.library

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.ImageFavorite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageFavoritesTagSheet(
    tags: List<ImageFavoriteTag>,
    selectedTag: ImageFavoriteTag?,
    onSelect: (ImageFavoriteTag?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val normalized = query.trim()
    val filtered = remember(tags, normalized) {
        tags.filter { it.label.contains(normalized, ignoreCase = true) || it.key.contains(normalized, ignoreCase = true) }
    }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "标签筛选") {
        RavenSearchField(query, { query = it }, placeholder = "搜索标签", modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { RavenFilterChip("所有标签", selectedTag == null, onClick = { onSelect(null) }) }
            items(filtered, key = ImageFavoriteTag::key) { tag ->
                val label = if (tag.namespace.isBlank()) tag.label else "${tag.label} · ${tag.namespace}"
                RavenFilterChip(label, selectedTag?.key == tag.key, onClick = { onSelect(tag) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageFavoritePreview(
    favorite: ImageFavorite,
    siteLabel: String,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onOpenReader: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val displayPage = favorite.pageIndex.coerceAtLeast(1)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = favorite.mediaTitle.ifBlank { favorite.mediaId },
        subtitle = "$siteLabel · 第 $displayPage 页 · ${formatRelativeTime(favorite.addedAt)}",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RavenImage(
                url = favorite.imageUrl.ifBlank { favorite.pageUrl },
                siteId = favorite.siteId,
                contentDescription = favorite.mediaTitle,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.85f).clip(RavenShapes.CardShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
            )
            RavenTextButton("从此页播放幻灯片", onPlay, leadingIcon = RavenIcons.Outlined.PlayArrow)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RavenDangerButton("取消收藏", onDelete, Modifier.weight(1f), outlined = true, maxLines = 2)
                RavenPrimaryButton(
                    text = "打开第 $displayPage 页",
                    onClick = onOpenReader,
                    modifier = Modifier.weight(1f),
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}
