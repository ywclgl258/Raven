package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import java.util.Locale

private const val COLLAPSED_TAG_COUNT = 16

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioWorkStatsRow(ui: AudioWorkUiState) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val parts = buildList {
        item?.id?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (ui.tracks.isNotEmpty()) add("${ui.tracks.size} 轨")
        RavenFormatters.formatDuration(item?.durationSeconds).takeIf { it.isNotEmpty() }?.let { add(it) }
        item?.rating?.takeIf { it > 0f }?.let { rating ->
            add("★ ${String.format(Locale.US, "%.2f", rating)}")
        }
        RavenFormatters.formatCount(item?.views).takeIf { it.isNotEmpty() }?.let { add("$it 收听") }
        item?.dateLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (parts.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        parts.forEachIndexed { index, part ->
            Text(
                text = part,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = if (index == 0) colors.inkPrimary else colors.inkTertiary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.SmallShape)
                    .background(if (index == 0) colors.surface2 else colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.SmallShape)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioCreatorChips(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
) {
    val circle = ui.detail?.item?.author?.name?.takeIf { it.isNotBlank() }
    val voiceActors = ui.detail?.authors.orEmpty()
        .map { it.name.trim() }
        .filter { it.isNotBlank() && it != circle }
        .distinct()
    if (circle == null && voiceActors.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (circle != null) {
            AudioCreatorPill(
                icon = Icons.Rounded.Groups,
                prefix = "社团",
                name = circle,
                onClick = { onSearchQuery(circle) },
            )
        }
        voiceActors.forEach { cv ->
            AudioCreatorPill(
                icon = Icons.Rounded.Mic,
                prefix = "CV",
                name = cv,
                onClick = { onSearchQuery(cv) },
            )
        }
    }
}

@Composable
private fun AudioCreatorPill(
    icon: ImageVector,
    prefix: String,
    name: String,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .clip(RavenShapes.PillShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .clickable(role = Role.Button, onClickLabel = "搜索$prefix $name") { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "$prefix · $name",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun collectAudioDisplayTags(ui: AudioWorkUiState): List<TagRef> {
    val detail = ui.detail
    val raw = buildList {
        addAll(detail?.tags.orEmpty())
        if (detail?.tags.isNullOrEmpty()) addAll(detail?.item?.tags.orEmpty())
        addAll(detail?.characters.orEmpty())
        addAll(detail?.categories.orEmpty())
    }
    return raw.distinctBy { it.label.lowercase() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandableTagChips(
    tags: List<TagRef>,
    onTagClick: (TagRef) -> Unit,
) {
    val colors = LocalRavenColors.current
    var expanded by remember(tags) { mutableStateOf(false) }
    val visibleTags = if (expanded || tags.size <= COLLAPSED_TAG_COUNT) tags else tags.take(COLLAPSED_TAG_COUNT)

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visibleTags.forEach { tag ->
            Text(
                text = tag.label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.10f))
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.28f), RavenShapes.PillShape)
                    .clickable(role = Role.Button) { onTagClick(tag) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (tags.size > COLLAPSED_TAG_COUNT) {
            Text(
                text = if (expanded) "收起标签" else "+${tags.size - COLLAPSED_TAG_COUNT} 更多",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkSecondary,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
internal fun AudioWorkDescription(description: String) {
    val colors = LocalRavenColors.current
    var expanded by remember { mutableStateOf(false) }
    Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = colors.inkSecondary,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(role = Role.Button) { expanded = !expanded },
    )
}

@Composable
internal fun AudioCommentsSection(comments: List<CommentItem>) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "评论（${comments.size}）",
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = colors.inkSecondary,
        )
        comments.take(5).forEach { comment ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = comment.author.ifBlank { "匿名" },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    comment.timestampLabel.takeIf { it.isNotBlank() }?.let { ts ->
                        Text(
                            text = ts,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.inkTertiary,
                        )
                    }
                }
                Text(
                    text = comment.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun AudioRelatedRow(
    items: List<MediaItem>,
    onOpen: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "相关推荐",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        items.take(6).forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.CardShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                    .clickable(role = Role.Button) { onOpen(item) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenImage(
                    url = item.coverUrl,
                    siteId = item.siteId,
                    contentDescription = item.title,
                    modifier = Modifier
                        .size(width = 64.dp, height = 44.dp)
                        .clip(RavenShapes.SmallShape),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        item.author?.name?.takeIf { it.isNotBlank() },
                        RavenFormatters.formatDuration(item.durationSeconds).takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
internal fun AudioWorkErrorPane(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelLarge,
                color = colors.crimson,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.4f), RavenShapes.PillShape)
                    .clickable(role = Role.Button) { onRetry() }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            )
        }
    }
}
