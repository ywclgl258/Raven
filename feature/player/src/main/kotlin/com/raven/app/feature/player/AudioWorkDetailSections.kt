package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.component.RavenDetailTag
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

/** Display-only normalization: language names stay intact, tags lose `#` and use Simplified Chinese. */
internal fun audioTagDisplayLabel(tag: TagRef): String {
    val raw = tag.label.ifBlank { tag.slug }
    return TagDisplayText.display(raw, tag.namespace)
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

@Composable
internal fun ExpandableTagChips(
    tags: List<TagRef>,
    onTagClick: (TagRef) -> Unit,
    onTagLongClick: (TagRef) -> Unit = {},
) {
    RavenCollapsibleTagSection(
        tags = tags,
        collapsedLimit = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
        horizontalPadding = 0.dp,
        key = { "${it.namespace}:${it.slug}:${it.label}" },
    ) { tag ->
        RavenDetailTag(
            tag = tag,
            label = audioTagDisplayLabel(tag),
            onClick = { onTagClick(tag) },
            onLongClick = { onTagLongClick(tag) },
        )
    }
}

@Composable
internal fun AudioCommentsSection(comments: List<CommentItem>) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = RavenSpacing.GridRow),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        RavenSectionHeader(title = "评论（${comments.size}）", horizontalPadding = 0.dp)
        comments.take(5).forEach { comment ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .ravenCardSurface(shape = RavenShapes.ControlShape)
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
                    style = MaterialTheme.typography.bodyMedium,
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
    val feedback = LocalRavenFeedback.current
    Column(modifier = Modifier.fillMaxWidth().padding(top = RavenSpacing.GridRow)) {
        RavenSectionHeader(title = "相关推荐", horizontalPadding = 0.dp)
        Spacer(modifier = Modifier.height(8.dp))
        items.take(6).forEach { item ->
            val interactionSource = remember(item.id) { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .ravenCardSurface()
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onOpen(item)
                    }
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
                            maxLines = 2,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
