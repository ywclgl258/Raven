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
import androidx.compose.foundation.layout.fillMaxSize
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
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.TagRef

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelDetailHeaderCard(
    detail: NovelDetail,
    state: NovelDetailUiState,
    onLocate: () -> Unit,
    onReadClick: (NovelChapterRef) -> Unit,
    onToggleFavorite: () -> Unit,
    onCoverClick: () -> Unit,
    onOpenBrowser: () -> Unit,
    onAuthorClick: ((AuthorRef) -> Unit)? = null,
    onTagClick: ((TagRef) -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val tint = rememberRavenCoverTint(detail.item.coverUrl, detail.item.siteId) ?: colors.crimson
    val firstChapter = if (state.history == null) detail.volumes.firstOrNull()?.chapters?.firstOrNull() else state.resumeChapter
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
        NovelHeaderSummaryRow(detail, onCoverClick, onAuthorClick, onTagClick)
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
        if (state.history != null) NovelResumeLocation(state, onLocate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RavenPrimaryButton(
                text = if (state.history != null) "继续阅读" else "开始阅读",
                onClick = { firstChapter?.let(onReadClick) },
                enabled = firstChapter != null,
                leadingIcon = RavenIcons.Outlined.AutoStories,
                modifier = Modifier.weight(1f),
            )
            RavenSecondaryButton(
                text = if (state.isFavorite) "已收藏" else "收藏",
                onClick = onToggleFavorite,
                leadingIcon = if (state.isFavorite) RavenIcons.Filled.Favorite else RavenIcons.Outlined.FavoriteBorder,
            )
            if (!detail.item.siteId.isLocal) {
                RavenTextButton(text = "网页", onClick = onOpenBrowser, accent = false, size = RavenButtonSize.Small)
            }
        }
    }
}

@Composable
private fun NovelResumeLocation(state: NovelDetailUiState, onLocate: () -> Unit) {
    val volume = state.detail?.volumes?.getOrNull(state.resumeVolumeIndex) ?: return
    val key = volume.id.ifBlank { state.resumeVolumeIndex.toString() }
    val chapter = state.resumeChapter
    val text = if (chapter != null) {
        val percent = state.chapterProgress[chapter.id]?.let { "${it.percent}%" }
        val location = listOfNotNull(volume.title.takeIf(String::isNotBlank), chapter.title, percent).joinToString(" · ")
        "上次读到 $location"
    } else {
        state.volumeErrors[key] ?: if (key in state.loadingVolumeIds) "正在查找上次章节…" else "未找到上次章节，请从目录选择"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = LocalRavenColors.current.inkSecondary,
        )
        RavenTextButton(text = "定位", onClick = onLocate, size = RavenButtonSize.Small)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NovelHeaderSummaryRow(
    detail: NovelDetail,
    onCoverClick: () -> Unit,
    onAuthorClick: ((AuthorRef) -> Unit)?,
    onTagClick: ((TagRef) -> Unit)?,
) {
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
            val author = detail.authors.firstOrNull()?.takeIf { it.name.isNotBlank() }
            val metaTail = listOfNotNull(
                detail.imprint.takeIf(String::isNotBlank),
                detail.statusLabel.takeIf(String::isNotBlank),
            ).joinToString(" · ")
            if (author != null || metaTail.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (author != null) {
                        val canTapAuthor = onAuthorClick != null && author.id.isNotBlank()
                        Text(
                            text = author.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (canTapAuthor) colors.crimson else colors.inkSecondary,
                            modifier = if (canTapAuthor) Modifier.clickable { onAuthorClick.invoke(author) } else Modifier,
                        )
                    }
                    if (metaTail.isNotEmpty()) {
                        Text(if (author != null) "· $metaTail" else metaTail, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    }
                }
            }
            val hasLazyVolumes = detail.volumes.any { it.lazyChapters && it.chapters.isEmpty() }
            val countText = if (hasLazyVolumes) "共 ${detail.volumes.size} 卷" else "共 ${detail.volumes.size} 卷 · ${detail.allChapters.size} 章"
            Text(countText, style = MaterialTheme.typography.labelMedium, color = colors.inkTertiary)
            if (detail.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    detail.tags.take(8).forEach { tag ->
                        val canTapTag = onTagClick != null && tag.slug.isNotBlank()
                        Box(
                            modifier = Modifier
                                .clip(RavenShapes.PillShape)
                                .background(colors.surface2)
                                .then(if (canTapTag) Modifier.clickable { onTagClick.invoke(tag) } else Modifier)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(tag.label, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NovelCenteredLoading(message: String) {
    val colors = LocalRavenColors.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RavenCircularProgress()
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
        }
    }
}
