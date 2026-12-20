package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.R
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem

@Composable
fun RavenWorkLoading(
    layout: RavenWorkDetailLayout,
    placeholderItem: MediaItem? = null,
    coverAspectRatio: Float? = null,
    coverContentScale: ContentScale = ContentScale.Crop,
) {
    val loading = stringResource(R.string.raven_detail_loading)
    RavenWorkDetailList(
        layout = layout,
        modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            stateDescription = loading
        },
        overview = {
            WorkSummarySkeleton(
                item = placeholderItem,
                ratio = coverAspectRatio ?: placeholderItem?.coverAspectRatio,
                scale = coverContentScale,
            )
        },
        wideBody = { RavenLoadingSkeleton() },
    ) {}
}

@Composable
private fun WorkSummarySkeleton(item: MediaItem?, ratio: Float?, scale: ContentScale) {
    val skeleton = Modifier.alpha(if (rememberRavenSkeletonVisible()) 1f else 0f)
    val progress = rememberRavenShimmerProgress()
    val title = item?.title.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
        RavenWorkSummary(
            cover = {
                if (item != null && item.coverUrl.isNotBlank()) {
                    WorkPreviewCover(item, scale)
                } else {
                    RavenSkeletonBox(Modifier.fillMaxSize(), RavenShapes.CardShape, progress = progress)
                }
            },
            coverAspectRatio = ratio,
        ) {
            if (title.isNotBlank()) {
                RavenDetailTitle(title)
            } else {
                RavenSkeletonBox(skeleton.fillMaxWidth().height(28.dp), progress = progress)
            }
            RavenSkeletonBox(skeleton.fillMaxWidth(0.58f).height(20.dp), progress = progress)
            RavenSkeletonBox(skeleton.fillMaxWidth(0.82f).height(16.dp), progress = progress)
        }
        val action = skeleton.fillMaxWidth().height(52.dp)
        if (rememberRavenSkeletonVisible(RAVEN_SLOW_LOAD_MS)) {
            Box(action, contentAlignment = Alignment.Center) {
                RavenShimmerText(
                    text = stringResource(R.string.raven_detail_waiting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalRavenColors.current.inkSecondary,
                    highlightColor = LocalRavenColors.current.inkPrimary,
                    maxLines = 2,
                )
            }
        } else {
            RavenSkeletonBox(action, RavenShapes.ButtonShape, progress = progress)
        }
        RavenSkeletonBox(skeleton.fillMaxWidth().height(60.dp), RavenShapes.CardShape, progress = progress)
    }
}

@Composable
private fun WorkPreviewCover(item: MediaItem, scale: ContentScale) {
    RavenWorkCover(
        url = item.coverUrl,
        siteId = item.siteId,
        title = item.title,
        onClick = null,
        contentScale = scale,
        modifier = Modifier.clearAndSetSemantics {},
    )
}

@Composable
fun RavenWorkErrorState(
    item: MediaItem?,
    title: String,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null,
) {
    val preview = item?.takeIf { it.title.isNotBlank() || it.coverUrl.isNotBlank() }
    RavenErrorState(
        title = title,
        message = message,
        onRetry = onRetry,
        modifier = modifier.fillMaxSize(),
        retryLabel = stringResource(R.string.raven_retry),
        secondaryActionLabel = secondaryActionLabel,
        onSecondaryActionClick = onSecondaryActionClick,
        leadingContent = if (preview == null) null else { compact ->
            if (!compact && preview.coverUrl.isNotBlank()) {
                val width = if (preview.kind.isAudio) 144.dp else 84.dp
                Box(Modifier.size(width, 112.dp)) { WorkPreviewCover(preview, ContentScale.Fit) }
            }
            if (preview.title.isNotBlank()) {
                Text(
                    text = preview.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = LocalRavenColors.current.inkSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}
