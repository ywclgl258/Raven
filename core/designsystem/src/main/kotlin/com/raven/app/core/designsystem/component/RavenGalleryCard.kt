package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

/**
 * Pure STATELESS frameless native-aspect-ratio card for comic, photo, and audio masonry grids.
 * Safely clamps aspect ratios via [RavenFormatters.clampAspectRatio] and displays a crisp
 * tabular page-count (or audio duration) pill.
 */
@Composable
fun RavenGalleryCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    aspectRatioOverride: Float? = null,
    onAspectRatioResolved: ((Float) -> Unit)? = null,
    progressFraction: Float? = null,
    badgeText: String? = null,
    showCaption: Boolean = true,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    var resolvedRatio by remember(item.compositeKey) { mutableStateOf<Float?>(null) }
    val effectiveRatio = RavenFormatters.clampAspectRatio(
        aspectRatio = aspectRatioOverride ?: resolvedRatio ?: item.coverAspectRatio,
    )
    val cornerLabel = remember(item.kind, item.pageCount, item.durationSeconds) {
        if (item.kind.isAudio) {
            RavenFormatters.formatDuration(item.durationSeconds)
        } else {
            RavenFormatters.formatPageCount(item.pageCount)
        }
    }
    val metadataLine = remember(item) { buildMediaMetadataLine(item) }

    Column(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .ravenFocusRing(focused = isFocused, shape = RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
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
            .testTag("raven_gallery_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        RavenGalleryCardPoster(
            item = item,
            effectiveRatio = effectiveRatio,
            showCaption = showCaption,
            badgeText = badgeText,
            cornerLabel = cornerLabel,
            progressFraction = progressFraction,
            onRatioResolved = { ratio ->
                val clamped = RavenFormatters.clampAspectRatio(ratio)
                resolvedRatio = clamped
                onAspectRatioResolved?.invoke(clamped)
            },
        )

        if (showCaption) {
            RavenGalleryCardCaption(item = item, metadataLine = metadataLine)
        }
    }
}

@Composable
private fun RavenGalleryCardPoster(
    item: MediaItem,
    effectiveRatio: Float,
    showCaption: Boolean,
    badgeText: String?,
    cornerLabel: String,
    progressFraction: Float?,
    onRatioResolved: (Float) -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(effectiveRatio)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1),
    ) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = if (showCaption) null else item.title,
            contentScale = ContentScale.Crop,
            onAspectRatioResolved = { ratio ->
                onRatioResolved(ratio)
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (!badgeText.isNullOrBlank()) {
            OverlayMicroBadge(
                text = badgeText,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
            )
        }

        if (cornerLabel.isNotEmpty()) {
            OverlayMicroBadge(
                text = cornerLabel,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 7.dp,
                        bottom = if (progressFraction != null && progressFraction > 0f) 9.dp else 7.dp,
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

        // Subtle static 0.5dp hairline over poster artwork
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
        )
    }
}

@Composable
private fun RavenGalleryCardCaption(
    item: MediaItem,
    metadataLine: String,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (metadataLine.isNotEmpty()) {
            Text(
                text = metadataLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
