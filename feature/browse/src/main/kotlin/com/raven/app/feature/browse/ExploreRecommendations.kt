package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenSkeletonBox
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

@Composable
internal fun RecommendationSkeleton() {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) {
                    RavenSkeletonBox(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.74f),
                        shape = RavenShapes.CardShape,
                    )
                }
            }
        }
    }
}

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
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("explore_recommendation_section"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "explore_rec_header") {
            RavenSectionHeader(
                title = "猜你喜欢",
                subtitle = if (uiState.likedWorksCount > 0) {
                    "基于 ${uiState.likedWorksCount} 个点赞作品的端侧口味画像"
                } else {
                    "点赞作品后自动生成端侧推荐"
                },
                actionLabel = if (uiState.likedWorksCount > 0) "换一批" else null,
                onActionClick = if (uiState.likedWorksCount > 0) onRefresh else null,
                modifier = Modifier.testTag("explore_rec_header"),
            )
        }

        item(key = "explore_rec_taste_profile") {
            if (uiState.likedTagWeights.isNotEmpty()) {
                ExploreTasteProfileCard(
                    tags = uiState.likedTagWeights,
                    onAdjust = onAdjustTag,
                )
            }
        }

        when {
            uiState.likedWorksCount == 0 -> item(key = "explore_rec_no_likes") {
                RavenEmptyState(
                    title = "还没有可用的口味画像",
                    message = "在浏览或阅读时点赞作品，渡鸦会在本地计算标签偏好并生成推荐。",
                    icon = RavenIcons.Outlined.ThumbUp,
                )
            }
            uiState.isLoading && uiState.recommendations.isEmpty() -> item(key = "explore_rec_loading") {
                RecommendationSkeleton()
            }
            uiState.recommendations.isEmpty() -> item(key = "explore_rec_empty") {
                RavenEmptyState(
                    title = "暂无推荐",
                    message = uiState.error ?: "点击「换一批」重新计算推荐。",
                )
            }
            else -> items(
                items = uiState.recommendations.chunked(3),
                key = { "explore_rec_row_${it.first().item.compositeKey}" },
            ) { rowCards ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowCards.forEach { card ->
                        ExploreRecommendationGridCard(
                            card = card,
                            onClick = { onOpenMedia(card.item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowCards.size) {
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
