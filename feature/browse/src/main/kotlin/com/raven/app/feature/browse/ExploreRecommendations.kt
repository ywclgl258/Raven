package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGalleryCardSkeleton
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

/**
 * 「发现 → 猜你喜欢」双分栏的第二栏：端侧口味画像调权 + 智能推荐瀑布流。
 * 全部计算与存储均在本地，公开浏览请求绝不携带点赞、历史或调权数据。
 */
@Composable
internal fun ExploreRecommendationSection(
    uiState: ExploreRecommendationsUiState,
    onOpenMedia: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    onAdjustTag: (TagRef, LibraryTagPreference) -> Unit,
    modifier: Modifier = Modifier,
    onExposed: (MediaItem) -> Unit = {},
    onSkipped: (MediaItem) -> Unit = {},
    onBlocked: (MediaItem) -> Unit = {},
    onRestoreBlocked: () -> Unit = {},
) {
    var feedbackTarget by remember { mutableStateOf<MediaItem?>(null) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = computeGalleryGridColumns(maxWidth.value.toInt())
        val scrollState = rememberLazyStaggeredGridState()
        RavenReselectScrollEffect(scrollState)
        LazyVerticalStaggeredGrid(
            state = scrollState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().testTag("explore_recommendation_section"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            verticalItemSpacing = RavenSpacing.GridRow,
        ) {
            item(key = "explore_rec_header", contentType = "header", span = StaggeredGridItemSpan.FullLine) {
                ExploreRecommendationHeader(uiState = uiState, onRefresh = onRefresh)
            }

            if (uiState.likedTagWeights.isNotEmpty()) {
                item(key = "explore_rec_taste_profile", contentType = "tags", span = StaggeredGridItemSpan.FullLine) {
                    ExploreTasteProfileCard(
                        tags = uiState.likedTagWeights,
                        onAdjust = onAdjustTag,
                    )
                }
            }

            recommendationCards(uiState, columns, onOpenMedia, onExposed) { feedbackTarget = it }
        }
    }

    feedbackTarget?.let { target ->
        ExploreRecommendationFeedbackSheet(
            item = target,
            blockedCount = uiState.blockedCount,
            onSkip = {
                onSkipped(target)
                feedbackTarget = null
            },
            onBlock = {
                onBlocked(target)
                feedbackTarget = null
            },
            onRestoreBlocked = {
                onRestoreBlocked()
                feedbackTarget = null
            },
            onDismiss = { feedbackTarget = null },
        )
    }
}

private fun LazyStaggeredGridScope.recommendationCards(
    uiState: ExploreRecommendationsUiState,
    columns: Int,
    onOpenMedia: (MediaItem) -> Unit,
    onExposed: (MediaItem) -> Unit,
    onLongClick: (MediaItem) -> Unit,
) {
    when {
        uiState.isLoading && uiState.recommendations.isEmpty() -> items(
            count = columns * 2, key = { "loading_$it" }, contentType = { "loading" },
        ) {
            RavenGalleryCardSkeleton()
        }
        uiState.recommendations.isEmpty() -> item(
            key = "explore_rec_empty", contentType = "empty", span = StaggeredGridItemSpan.FullLine,
        ) {
            RavenEmptyState(
                title = "暂无推荐",
                message = uiState.error ?: "这批公开来源中没有可推荐的新作品，可以点击「换一批」重试。",
            )
        }
        else -> items(uiState.recommendations, key = { it.item.browseKey }, contentType = { "work" }) { card ->
            LaunchedEffect(card.item.browseKey) { onExposed(card.item) }
            ExploreRecommendationGridCard(
                card = card,
                onClick = { onOpenMedia(card.item) },
                onLongClick = { onLongClick(card.item) },
            )
        }
    }
}

@Composable
private fun ExploreRecommendationHeader(
    uiState: ExploreRecommendationsUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RavenSectionHeader(
        title = "猜你喜欢",
        subtitle = when {
            uiState.error != null && uiState.recommendations.isNotEmpty() -> stringResource(R.string.browse_rec_refresh_failed)
            uiState.likedWorksCount > 0 -> stringResource(R.string.browse_rec_liked, uiState.likedWorksCount)
            else -> stringResource(R.string.browse_rec_discover)
        },
        horizontalPadding = 0.dp,
        actionLabel = stringResource(if (uiState.isLoading) R.string.browse_rec_refreshing else R.string.browse_rec_refresh),
        onActionClick = onRefresh,
        actionEnabled = !uiState.isLoading,
        showActionChevron = false,
        modifier = modifier.testTag("explore_rec_header"),
    )
}
