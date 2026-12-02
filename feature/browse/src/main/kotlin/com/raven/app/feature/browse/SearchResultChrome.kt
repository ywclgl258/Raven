package com.raven.app.feature.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CrossSitePaginationHeader(
    onLoadMoreSite: (SiteId) -> Unit,
    loadableBuckets: List<CrossSiteBucketState>,
    isLoadingAny: Boolean,
    sourceNames: String,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when {
                loadableBuckets.isEmpty() -> "正在加载更多来源…"
                sourceNames.length > 24 -> "还可从 ${loadableBuckets.size} 个来源继续加载"
                else -> "还可从 $sourceNames 继续加载"
            },
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (isLoadingAny) {
            RavenCircularProgress(
                size = 14.dp,
                strokeWidth = 1.8.dp,
                color = colors.crimson,
            )
        } else {
            RavenTextButton(
                text = if (loadableBuckets.size > 1) "全部加载" else "加载更多",
                onClick = { loadableBuckets.forEach { onLoadMoreSite(it.site.id) } },
                modifier = Modifier.testTag("cross_footer_load_all"),
                maxLines = 2,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourcePaginationActions(
    buckets: List<CrossSiteBucketState>,
    onLoadMoreSite: (SiteId) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        buckets.forEach { bucket ->
            val interactionSource = remember(bucket.site.id) { MutableInteractionSource() }
            val hasPaginationError = bucket.errorMessage != null
            val canLoadMore = bucket.hasMore && !bucket.isLoadingMore
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface1)
                    .border(
                        width = 0.5.dp,
                        color = if (hasPaginationError) colors.error.copy(alpha = 0.35f) else colors.hairline,
                        shape = RavenShapes.PillShape,
                    )
                    .ravenSpringPress(interactionSource = interactionSource, enabled = canLoadMore)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = canLoadMore, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onLoadMoreSite(bucket.site.id)
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("cross_footer_load_more_${bucket.site.id.value}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = bucket.site.shortName,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasPaginationError) colors.error else colors.inkPrimary,
                    maxLines = 1,
                )
                when {
                    bucket.isLoadingMore -> RavenCircularProgress(
                        size = 12.dp,
                        strokeWidth = 1.6.dp,
                        color = colors.crimson,
                    )
                    hasPaginationError -> Text(
                        text = "重试",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error,
                    )
                    else -> Text(
                        text = "+更多",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.crimson,
                    )
                }
            }
        }
    }
}

/** 搜索结果边缘控件：跨站分页脚注、站点标签、状态 Chip 与目录跳转卡。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CrossSitePaginationFooter(
    buckets: List<CrossSiteBucketState>,
    onLoadMoreSite: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val loadableBuckets = buckets.filter { it.hasMore }
    val isLoadingAny = buckets.any { it.isLoadingMore }
    val sourceNames = loadableBuckets.joinToString("、") { it.site.shortName }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 10.dp)
            .testTag("cross_site_pagination_footer"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CrossSitePaginationHeader(onLoadMoreSite, loadableBuckets, isLoadingAny, sourceNames)

        val paginationError = buckets.firstNotNullOfOrNull { it.errorMessage }
        if (!paginationError.isNullOrBlank()) {
            Text(
                text = paginationError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("cross_footer_pagination_error"),
            )
        }

        SourcePaginationActions(buckets, onLoadMoreSite)
    }
}
