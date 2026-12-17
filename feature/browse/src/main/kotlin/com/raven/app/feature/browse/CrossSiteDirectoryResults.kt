package com.raven.app.feature.browse

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.filter

internal fun LazyStaggeredGridScope.directoryResultItems(
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
) {
    val dirBucketsWithResults = uiState.crossSiteDirectoryBuckets.filter {
        it.status == CrossSiteStatus.SUCCESS && it.items.isNotEmpty()
    }
    if (dirBucketsWithResults.isNotEmpty()) {
        item(
            key = "cross_dir_header",
            span = StaggeredGridItemSpan.FullLine,
        ) {
            Text(
                text = "目录站直达",
                style = MaterialTheme.typography.titleSmall,
                color = LocalRavenColors.current.inkSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        dirBucketsWithResults.forEach { bucket ->
            val previewItems = bucket.items.take(3)
            previewItems.forEach { dirItem ->
                item(
                    key = "cross_dir_${dirItem.browseKey}",
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    DirectoryJumpCard(
                        title = dirItem.title,
                        subtitle = "${bucket.site.displayName} · 目录直达",
                        onClick = {
                            navigator.openSearchResultItem(
                                plugin = pluginResolver(bucket.site.id),
                                item = dirItem,
                            )
                        },
                    )
                }
            }
            if (bucket.items.size > 3) {
                item(
                    key = "cross_dir_more_${bucket.site.id.value}",
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    DirectoryJumpCard(
                        title = "在 ${bucket.site.displayName} 查看全部 ${bucket.items.size} 条目录结果",
                        subtitle = "关键词：${uiState.submittedQuery}",
                        onClick = {
                            val terms = parseSearchTagExclusions(uiState.submittedQuery)
                            navigator.openSiteFeed(
                                RavenRoute.SiteFeed(
                                    siteId = bucket.site.id.value,
                                    query = terms.query.takeIf { it.isNotBlank() },
                                    title = "${bucket.site.shortName} · ${terms.query}",
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}
