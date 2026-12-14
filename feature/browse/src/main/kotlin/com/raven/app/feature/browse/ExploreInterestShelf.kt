package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun ExploreInterestShelf(state: ExploreInterestState, navigator: BrowseNavigator, onManage: () -> Unit) {
    Column(Modifier.testTag("explore_interests")) {
        RavenSectionHeader(
            title = "我的兴趣", actionLabel = if (state.selection == null) "添加" else "调整",
            onActionClick = onManage,
        )
        if (state.cards.isEmpty()) {
            val notice = when (state.selection?.enabled) {
                null -> "可在浏览时将站点、栏目或标签加入兴趣。"
                false -> "已关闭 · ${state.selectionLabel.orEmpty()}"
                true -> "${state.selectionLabel.orEmpty()} · 浏览更多作品后可获得推荐"
            }
            Text(
                text = notice, modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall, color = LocalRavenColors.current.inkSecondary,
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("explore_interest_works"),
            ) {
                items(state.cards, key = { it.item.browseKey }) { card ->
                    ExploreRecommendationGridCard(card, { navigator.openMedia(card.item) }, Modifier.width(148.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreInterestSheet(state: ExploreUiState, actions: ExploreDiscoveryActions, onDismiss: () -> Unit) {
    val interests = state.interests
    val site = state.activeSite
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "我的兴趣",
        subtitle = interests.selectionLabel?.let { "当前兴趣 · $it" } ?: "兴趣保存在此设备。",
        modifier = Modifier.testTag("explore_interest_sheet"),
    ) {
        LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            interests.selection?.let { saved ->
                item(key = "manage") {
                    RavenGroupedSection {
                        RavenGroupedRow(
                            if (saved.enabled) "关闭兴趣作品" else "开启兴趣作品",
                            subtitle = if (saved.enabled) "保留当前选择" else null,
                            onClick = { actions.onSetInterestEnabled(!saved.enabled); onDismiss() },
                        )
                        RavenGroupedDivider()
                        RavenGroupedRow("清除兴趣选择", destructive = true, onClick = { actions.onClearInterest(); onDismiss() })
                    }
                }
            }
            if (site != null && interests.canChoose) item(key = "choose") {
                RavenGroupedSection {
                    RavenGroupedRow(
                        "加入兴趣 · ${site.displayName} · ${state.interestKind.displayLabel()}",
                        subtitle = if (interests.selection != null) "替换当前兴趣" else null,
                        onClick = { actions.onSaveInterest(null, null); onDismiss() },
                    )
                    val section = state.interestSection?.takeIf { state.isBrowsing && !it.requiresAuth && !state.authGateRequired }
                    if (section != null) {
                        RavenGroupedDivider()
                        RavenGroupedRow("加入栏目 · ${section.interestLabel(state.interestKind)}", onClick = { actions.onSaveInterest(section, null); onDismiss() })
                    }
                    interests.tags.forEach { tag ->
                        RavenGroupedDivider()
                        RavenGroupedRow("加入标签 · ${tag.label}", onClick = { actions.onSaveInterest(null, tag); onDismiss() })
                    }
                }
            }
        }
    }
}
