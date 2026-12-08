package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind

/**
 * Pure STATELESS horizontal media row for search results, watch/read history, shelves,
 * favorites, and downloads.
 */
@Composable
fun RavenCompactMediaRow(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    subtitle: String? = null,
    progressFraction: Float? = null,
    badgeText: String? = null,
    statusContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isVideo = item.kind == MediaKind.VIDEO
    val thumbWidth = if (isVideo) 118.dp else 68.dp
    val thumbHeight = if (isVideo) 68.dp else 90.dp
    val cornerLabel = remember(item.durationSeconds, item.pageCount, isVideo) {
        resolveCompactCornerLabel(item, isVideo)
    }
    val resolvedSubtitle = subtitle ?: remember(item) { buildMediaMetadataLine(item) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .semantics(mergeDescendants = true) {}
            .ravenSpringPress(interactionSource = interactionSource)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(
                width = 0.5.dp,
                color = colors.hairline,
                shape = RavenShapes.CardShape,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onLongClickLabel = onLongClick?.let { "更多操作" },
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
                onLongClick = onLongClick?.let { callback ->
                    {
                        feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                        callback()
                    }
                },
            )
            .padding(10.dp)
            .testTag("raven_compact_row_${item.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenCompactRowThumb(
            item = item,
            thumbWidth = thumbWidth,
            thumbHeight = thumbHeight,
            badgeText = badgeText,
            cornerLabel = cornerLabel,
            progressFraction = progressFraction,
        )

        RavenCompactRowText(
            item = item,
            resolvedSubtitle = resolvedSubtitle,
            statusContent = statusContent,
        )

        if (trailingContent != null) {
            trailingContent()
        }
    }
}

private fun resolveCompactCornerLabel(item: MediaItem, isVideo: Boolean): String =
    if (isVideo) {
        RavenFormatters.formatDuration(item.durationSeconds)
    } else {
        RavenFormatters.formatPageCount(item.pageCount)
    }

@Composable
private fun RavenCompactRowThumb(
    item: MediaItem,
    thumbWidth: Dp,
    thumbHeight: Dp,
    badgeText: String?,
    cornerLabel: String,
    progressFraction: Float?,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .width(thumbWidth)
            .height(thumbHeight)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2),
    ) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        if (!badgeText.isNullOrBlank()) {
            OverlayMicroBadge(
                text = badgeText,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp),
            )
        }

        if (cornerLabel.isNotEmpty()) {
            OverlayMicroBadge(
                text = cornerLabel,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 4.dp,
                        bottom = if (progressFraction != null && progressFraction > 0f) 6.dp else 4.dp,
                    ),
            )
        }

        if (progressFraction != null && progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = progressFraction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
        )
    }
}

@Composable
private fun RowScope.RavenCompactRowText(
    item: MediaItem,
    resolvedSubtitle: String,
    statusContent: (@Composable () -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (resolvedSubtitle.isNotEmpty()) {
            Text(
                text = resolvedSubtitle,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (statusContent != null) {
            Spacer(modifier = Modifier.height(1.dp))
            statusContent()
        }
    }
}
