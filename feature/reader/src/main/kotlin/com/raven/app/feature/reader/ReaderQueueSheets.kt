package com.raven.app.feature.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.displayKindLabel

@Composable
internal fun ReaderQueueHeading(session: PlaybackQueueSession, onDismiss: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.SkipNext,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "队列下一项 · ${session.title}（剩余 ${session.remainingCount}）",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        RavenIconButton(
            onClick = onDismiss,
            contentDescription = "稍后",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Close,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun ReaderQueueActions(onContinueNext: () -> Unit, onEndQueue: () -> Unit, next: MediaItem) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenPrimaryButton(
            text = when {
                next.kind.isVideo -> "播放下一项"
                next.kind.isAudio -> "收听下一项"
                else -> "阅读下一本"
            },
            onClick = onContinueNext,
            modifier = Modifier.weight(1f),
            variant = RavenPrimaryButtonVariant.Cta,
            leadingIcon = RavenIcons.Filled.PlayArrow,
            maxLines = 2,
        )
        RavenSecondaryButton(text = "结束队列", onClick = onEndQueue)
    }
}

@Composable
internal fun QueueNextConfirmationCard(
    session: PlaybackQueueSession,
    onContinueNext: () -> Unit,
    onDismiss: () -> Unit,
    onEndQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val next = session.nextItem ?: return
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .ravenFrostedSurface(
                reduceTransparency = reduceTransparency,
                shape = RavenShapes.CardShape,
                borderColor = colors.crimson.copy(alpha = 0.40f),
            )
            .padding(14.dp)
            .testTag(ReaderTestTags.READER_QUEUE_NEXT_CARD),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ReaderQueueHeading(session, onDismiss)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenImage(
                url = next.coverUrl,
                siteId = next.siteId,
                contentDescription = next.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(56.dp)
                    .height(74.dp)
                    .clip(RavenShapes.ControlShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = next.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val kindLabel = when (next.kind) {
                    MediaKind.VIDEO -> ResolvedLink.Video(next.siteId, next.id, next.url)
                    MediaKind.AUDIO -> ResolvedLink.Audio(next.siteId, next.id, next.url)
                    MediaKind.COMIC, MediaKind.SERIAL_COMIC, MediaKind.PHOTO ->
                        ResolvedLink.Gallery(next.siteId, next.id, next.url)
                    MediaKind.NOVEL -> ResolvedLink.Novel(next.siteId, next.id, next.url)
                }.displayKindLabel(detailed = false)
                Text(
                    text = if (session.offlineOnly) "$kindLabel · 离线队列" else kindLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }

        ReaderQueueActions(onContinueNext, onEndQueue, next)
    }
}

internal fun readerModeLabel(mode: ReaderMode): String = when (mode) {
    ReaderMode.STRIP -> "条漫"
    ReaderMode.LTR -> "左到右"
    ReaderMode.RTL -> "右到左"
    ReaderMode.SPREAD -> "横屏双页"
}

internal fun readerFitLabel(fit: ReaderFit): String = when (fit) {
    ReaderFit.WIDTH -> "适宽"
    ReaderFit.HEIGHT -> "适高"
    ReaderFit.ORIGINAL -> "原尺寸"
}
