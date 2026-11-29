package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenEmptyState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ThumbUp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSkeletonBox
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WeightedTagDisplay
import kotlin.math.roundToInt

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
                    icon = Icons.Outlined.ThumbUp,
                )
            }
            uiState.isLoading && uiState.recommendations.isEmpty() -> item(key = "explore_rec_loading") {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreTasteProfileCard(
    tags: List<WeightedTagDisplay>,
    onAdjust: (TagRef, LibraryTagPreference) -> Unit,
) {
    if (tags.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        RavenSecondaryButton(
            text = if (expanded) "收起端侧口味画像" else "端侧口味画像",
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
        )
        if (expanded) {
            tags.forEach { entry ->
                RavenTextButton(
                    text = "${entry.displayLabel} · ${entry.preference.label(entry.normalizedWeight)}",
                    onClick = { selectedTag = entry.key() },
                )
            }
        }
    }
    tags.firstOrNull { it.key() == selectedTag }?.let { entry ->
        RavenBottomSheet(
            title = entry.displayLabel,
            subtitle = "当前：${entry.preference.label(entry.normalizedWeight)}",
            onDismissRequest = { selectedTag = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LibraryTagPreference.entries.forEach { choice ->
                    RavenTextButton(
                        text = when (choice) {
                            LibraryTagPreference.DEFAULT -> "恢复默认权重"
                            LibraryTagPreference.REDUCED -> "降低权重"
                            LibraryTagPreference.BLOCKED -> "屏蔽此标签"
                        },
                        onClick = {
                            onAdjust(entry.tag, choice)
                            selectedTag = null
                        },
                    )
                }
                Text("标签偏好保存在此设备。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun ExploreRecommendationGridCard(
    card: SmartRecommendationCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (card.item.kind.isVideo) 16f / 10f else 0.74f)
                .background(colors.surface2),
        ) {
            RavenImage(
                url = card.item.coverUrl,
                siteId = card.item.siteId,
                contentDescription = card.item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.canvas.copy(alpha = 0.78f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    text = card.siteLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = card.item.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = card.reason,
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun WeightedTagDisplay.key(): String = "${tag.namespace}:${tag.slug.ifBlank { tag.label }}"

private fun LibraryTagPreference.label(weight: Float): String = when (this) {
    LibraryTagPreference.DEFAULT -> "${(weight * 100).roundToInt()}%"
    LibraryTagPreference.REDUCED -> "已降权 ${(weight * 100).roundToInt()}%"
    LibraryTagPreference.BLOCKED -> "已屏蔽"
}
