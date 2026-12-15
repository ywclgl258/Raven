package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAvatar
import com.raven.app.core.designsystem.component.RavenAvatarSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.CommentStyle
import com.raven.app.core.model.DiscussionLayout

/** Frosted bottom pill showing CBZ / export progress on the gallery detail screen. */
@Composable
internal fun GalleryExportProgressPill(exportText: String) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .ravenFrostedSurface(
                reduceTransparency = LocalReduceTransparency.current,
                shape = RavenShapes.PillShape,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenCircularProgress(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = colors.crimson,
        )
        Text(
            text = exportText,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = colors.inkPrimary,
        )
    }
}

@Composable
internal fun GalleryCommentsSection(
    comments: List<CommentItem>,
    layout: DiscussionLayout,
    showAllComments: Boolean,
    onExpandAllComments: () -> Unit,
) {
    val displayedComments = if (showAllComments) comments else comments.take(layout.detailCount)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenGroupedSection(
            title = "评论 (${comments.size})",
        ) {
            displayedComments.forEachIndexed { index, comment ->
                if (index > 0 && layout.dividers) RavenGroupedDivider()
                WorkCommentRow(comment, layout)
            }
        }
        if (!showAllComments && comments.size > layout.detailCount) {
            RavenSecondaryButton(
                text = "展开全部 ${comments.size} 条评论",
                onClick = onExpandAllComments,
                modifier = Modifier.fillMaxWidth(),
                variant = RavenSecondaryButtonVariant.Surface1,
            )
        }
    }
}

private val avatarSizes = mapOf(
    CommentAvatar.SMALL to RavenAvatarSize.SM,
    CommentAvatar.MEDIUM to RavenAvatarSize.MD,
    CommentAvatar.LARGE to RavenAvatarSize.LG,
)

@Composable
internal fun WorkCommentRow(comment: CommentItem, layout: DiscussionLayout, maxLines: Int = Int.MAX_VALUE) {
    val colors = LocalRavenColors.current
    val name = comment.author.ifBlank { "匿名" }
    val (spacing, body) = when (layout.style) {
        CommentStyle.COMPACT -> 6.dp to MaterialTheme.typography.bodySmall
        CommentStyle.STANDARD -> 10.dp to MaterialTheme.typography.bodyMedium
        CommentStyle.RELAXED -> 14.dp to MaterialTheme.typography.bodyLarge
    }
    val metadata = listOfNotNull(
        comment.timestampLabel.takeIf { layout.showTime && it.isNotBlank() },
        comment.likes?.takeIf { layout.showLikes && it >= 0 }?.let { "$it 赞" },
    ).joinToString(" · ")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = spacing),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        avatarSizes[layout.avatar]?.let { size ->
            RavenAvatar(name = name, size = size, imageUrl = comment.avatarUrl.takeIf { it.startsWith("https://") })
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.crimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = comment.body,
                style = body,
                color = colors.inkPrimary,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (metadata.isNotBlank()) {
                Text(
                    text = metadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
            }
        }
    }
}
