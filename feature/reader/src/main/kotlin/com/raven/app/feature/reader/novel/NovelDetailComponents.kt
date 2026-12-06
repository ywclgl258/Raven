package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelDetailHeaderCard(
    detail: NovelDetail,
    isFavorite: Boolean,
    resumeChapter: NovelChapterRef?,
    onReadClick: (NovelChapterRef) -> Unit,
    onToggleFavorite: () -> Unit,
    onCoverClick: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val tint = rememberRavenCoverTint(detail.item.coverUrl, detail.item.siteId) ?: colors.crimson
    val firstChapter = resumeChapter ?: detail.allChapters.firstOrNull()
    val isResuming = resumeChapter != null && resumeChapter != detail.allChapters.firstOrNull()
    var descExpanded by remember(detail.item.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.16f), colors.surface1)))
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NovelHeaderSummaryRow(detail, onCoverClick)
        if (detail.description.isNotBlank()) {
            Text(
                text = detail.description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                maxLines = if (descExpanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { descExpanded = !descExpanded },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RavenPrimaryButton(
                text = if (isResuming) "继续：${firstChapter?.title.orEmpty()}" else "开始阅读",
                onClick = { firstChapter?.let(onReadClick) },
                enabled = firstChapter != null,
                leadingIcon = RavenIcons.Outlined.AutoStories,
                modifier = Modifier.weight(1f),
            )
            RavenSecondaryButton(
                text = if (isFavorite) "已收藏" else "收藏",
                onClick = onToggleFavorite,
                leadingIcon = if (isFavorite) RavenIcons.Filled.Favorite else RavenIcons.Outlined.FavoriteBorder,
            )
            RavenTextButton(text = "网页", onClick = onOpenBrowser, accent = false, size = RavenButtonSize.Small)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NovelHeaderSummaryRow(detail: NovelDetail, onCoverClick: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        RavenImage(
            url = detail.item.coverUrl,
            siteId = detail.item.siteId,
            contentDescription = detail.item.title,
            modifier = Modifier
                .width(104.dp)
                .aspectRatio(0.72f)
                .clip(RavenShapes.CardShape)
                .clickable(enabled = detail.item.coverUrl.isNotBlank(), onClick = onCoverClick),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(detail.item.title, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            val meta = listOfNotNull(
                detail.authors.firstOrNull()?.name?.takeIf(String::isNotBlank),
                detail.imprint.takeIf(String::isNotBlank),
                detail.statusLabel.takeIf(String::isNotBlank),
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            Text("共 ${detail.volumes.size} 卷 · ${detail.allChapters.size} 章", style = MaterialTheme.typography.labelMedium, color = colors.inkTertiary)
            if (detail.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    detail.tags.take(8).forEach { tag ->
                        Box(modifier = Modifier.clip(RavenShapes.PillShape).background(colors.surface2).padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Text(tag.label, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        }
                    }
                }
            }
        }
    }
}
