package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGalleryCardSkeleton
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenSectionHeader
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
    onExposed: (MediaItem) -> Unit = {},
    onSkipped: (MediaItem) -> Unit = {},
    onBlocked: (MediaItem) -> Unit = {},
    onRestoreBlocked: () -> Unit = {},
    modifier: Modifier = Modifier,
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 14.dp,
        ) {
            item(key = "explore_rec_header", span = StaggeredGridItemSpan.FullLine) {
                ExploreRecommendationHeader(uiState = uiState, onRefresh = onRefresh)
            }

            if (uiState.likedTagWeights.isNotEmpty()) {
                item(key = "explore_rec_taste_profile", span = StaggeredGridItemSpan.FullLine) {
                    ExploreTasteProfileCard(
                        tags = uiState.likedTagWeights,
                        onAdjust = onAdjustTag,
                    )
                }
            }

            when {
                uiState.isLoading && uiState.recommendations.isEmpty() -> items(columns * 2, key = { "loading_$it" }) {
                    RavenGalleryCardSkeleton()
                }
                uiState.recommendations.isEmpty() -> item(key = "explore_rec_empty", span = StaggeredGridItemSpan.FullLine) {
                    RavenEmptyState(
                        title = "暂无推荐",
                        message = uiState.error ?: "这批公开来源中没有可推荐的新作品，可以点击「换一批」重试。",
                    )
                }
                else -> items(uiState.recommendations, key = { it.item.compositeKey }) { card ->
                    LaunchedEffect(card.item.compositeKey) { onExposed(card.item) }
                    ExploreRecommendationGridCard(
                        card = card,
                        onClick = { onOpenMedia(card.item) },
                        onLongClick = { feedbackTarget = card.item },
                    )
                }
            }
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

/** Header of the recommendation grid: title, taste-profile hint and the refresh action. */
@Composable
private fun ExploreRecommendationHeader(
    uiState: ExploreRecommendationsUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RavenSectionHeader(
        title = "猜你喜欢",
        subtitle = if (uiState.likedWorksCount > 0) {
            "基于 ${uiState.likedWorksCount} 个点赞作品的端侧口味画像"
        } else {
            "先看看公开站点的作品，点赞后会优先推荐相似内容"
        },
        actionLabel = "换一批",
        onActionClick = onRefresh,
        modifier = modifier.testTag("explore_rec_header"),
    )
}
