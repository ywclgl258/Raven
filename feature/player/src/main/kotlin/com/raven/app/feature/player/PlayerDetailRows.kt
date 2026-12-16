package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.TimeBookmark

/** 详情页列表行：时间书签行与评论行。 */

@Composable
internal fun TimeBookmarkRow(
    bookmark: TimeBookmark,
    onJump: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    val isSegment = bookmark.endPositionMs != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = if (isSegment) "循环播放片段" else "跳转到书签",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onJump()
            }
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenStatusPill(
            text = if (isSegment) "A–B" else RavenFormatters.formatDurationMs(bookmark.positionMs),
            tone = RavenStatusTone.ACCENT,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = bookmark.label.ifBlank {
                    if (isSegment) "片段循环" else "时间点 ${RavenFormatters.formatDurationMs(bookmark.positionMs)}"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                maxLines = 2,
            )
            val detail = bookmark.detailCaption(isSegment)
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkSecondary,
                    maxLines = 2,
                )
            }
        }

        RavenIconButton(onClick = onEdit, contentDescription = "编辑书签") {
            Icon(
                imageVector = RavenIcons.Outlined.Edit,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        RavenIconButton(onClick = onDelete, contentDescription = "删除书签") {
            Icon(
                imageVector = RavenIcons.Outlined.Delete,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal fun formatBookmarkPosition(positionMs: Long, endPositionMs: Long?): String {
    val start = RavenFormatters.formatDurationMs(positionMs)
    return endPositionMs?.let { "$start → ${RavenFormatters.formatDurationMs(it)}" } ?: start
}

private fun TimeBookmark.detailCaption(isSegment: Boolean): String =
    if (isSegment) {
        listOf(formatBookmarkPosition(positionMs, endPositionMs), groupName)
            .filter(String::isNotBlank).joinToString(" · ")
    } else {
        groupName
    }

@Composable
internal fun PlayerCommentRow(
    comment: CommentItem,
    layout: DiscussionLayout,
    maxDurationMs: Long?,
    onSeekTo: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = comment.author.ifBlank { "匿名用户" },
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val suffix = buildList {
                if (layout.showTime && comment.timestampLabel.isNotBlank()) add(comment.timestampLabel)
                comment.likes?.takeIf { layout.showLikes && it > 0 }?.let { add("${RavenFormatters.formatCount(it.toLong())} 赞") }
            }.joinToString(" · ")
            if (suffix.isNotEmpty()) {
                Text(
                    text = suffix,
                    style = RavenTabularTextStyle,
                    color = colors.inkTertiary,
                )
            }
        }
        TimestampText(
            text = comment.body,
            maxDurationMs = maxDurationMs,
            onSeekTo = onSeekTo,
        )
    }
}
