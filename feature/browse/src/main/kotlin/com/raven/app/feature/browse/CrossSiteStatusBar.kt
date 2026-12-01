package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId

internal fun LazyListScope.crossSiteProgress(
    uiState: SearchUiState,
    completedBuckets: Int,
    totalBuckets: Int,
) {
    item(key = "cross_progress_pill") {
        val label = buildString {
            append(if (uiState.isCrossSiteSearching) "并发 " else "完成 ")
            append("$completedBuckets/$totalBuckets")
            if (uiState.crossSiteErrorCount > 0) {
                append(" · 异常${uiState.crossSiteErrorCount}")
            }
        }
        RavenStatusPill(
            text = label,
            tone = when {
                uiState.isCrossSiteSearching -> RavenStatusTone.ACCENT
                uiState.crossSiteErrorCount > 0 -> RavenStatusTone.WARNING
                else -> RavenStatusTone.NEUTRAL
            },
            modifier = Modifier.testTag("cross_site_progress_pill"),
        )
    }
}

internal fun LazyListScope.emptySourceChips(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    onToggleFilterSite: (SiteId) -> Unit,
    onRetrySite: (SiteId) -> Unit,
    onLoadMoreSite: (SiteId) -> Unit,
    emptyBuckets: List<CrossSiteBucketState>,
    showEmptyBuckets: MutableState<Boolean>,
) {
    if (emptyBuckets.isNotEmpty()) {
        item(key = "cross_empty_toggle") {
            RavenFilterChip(
                label = if (showEmptyBuckets.value) "收起空源 (${emptyBuckets.size})" else "空结果 (${emptyBuckets.size})",
                selected = showEmptyBuckets.value,
                onClick = { showEmptyBuckets.value = !showEmptyBuckets.value },
                modifier = Modifier.testTag("cross_status_empty_toggle"),
            )
        }
        if (showEmptyBuckets.value) {
            items(emptyBuckets, key = { "status_empty_${it.site.id.value}" }) { bucket ->
                CrossSiteStatusChip(
                    bucket = bucket,
                    selected = uiState.crossSiteFilterSiteId == bucket.site.id,
                    onFilterClick = { onToggleFilterSite(bucket.site.id) },
                    onRetryClick = { onRetrySite(bucket.site.id) },
                    onLoadMoreClick = { onLoadMoreSite(bucket.site.id) },
                    onAuthClick = { navigator.openSiteAccount(bucket.site.id) },
                )
            }
        }
    }
}

@Composable
internal fun CrossSiteStatusBar(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    statusBarVisible: Boolean,
    statusBarEnter: EnterTransition,
    statusBarExit: ExitTransition,
    onToggleFilterSite: (SiteId) -> Unit,
    onRetrySite: (SiteId) -> Unit,
    onLoadMoreSite: (SiteId) -> Unit,
    emptyBuckets: List<CrossSiteBucketState>,
    primaryBuckets: List<CrossSiteBucketState>,
    completedBuckets: Int,
    totalBuckets: Int,
    showEmptyBuckets: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    if (uiState.crossSiteBuckets.isNotEmpty()) {
        AnimatedVisibility(
            visible = statusBarVisible,
            enter = statusBarEnter,
            exit = statusBarExit,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .testTag("cross_site_status_bar"),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    crossSiteProgress(uiState, completedBuckets, totalBuckets)
                    items(primaryBuckets, key = { "status_${it.site.id.value}" }) { bucket ->
                        CrossSiteStatusChip(
                            bucket = bucket,
                            selected = uiState.crossSiteFilterSiteId == bucket.site.id,
                            onFilterClick = { onToggleFilterSite(bucket.site.id) },
                            onRetryClick = { onRetrySite(bucket.site.id) },
                            onLoadMoreClick = { onLoadMoreSite(bucket.site.id) },
                            onAuthClick = { navigator.openSiteAccount(bucket.site.id) },
                        )
                    }
                    emptySourceChips(
                        uiState, navigator, onToggleFilterSite, onRetrySite, onLoadMoreSite, emptyBuckets,
                        showEmptyBuckets,
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            }
        }
    }
}
