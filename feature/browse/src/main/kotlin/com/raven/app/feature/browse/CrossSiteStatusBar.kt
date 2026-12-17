package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId

@Composable
internal fun CrossSiteStatusBar(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    visible: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    onToggleFilterSite: (SiteId) -> Unit,
    onRetrySite: (SiteId) -> Unit,
    onLoadMoreSite: (SiteId) -> Unit,
) {
    if (uiState.crossSiteBuckets.isEmpty()) return
    var expanded by rememberSaveable(uiState.submittedQuery) { mutableStateOf(false) }
    val filter = uiState.crossSiteBuckets.firstOrNull { it.site.id == uiState.crossSiteFilterSiteId }
    val summary = if (uiState.isCrossSiteSearching) {
        stringResource(R.string.browse_search_status, uiState.crossSiteCompletedCount, uiState.crossSiteBuckets.size)
    } else {
        stringResource(R.string.browse_search_status_done, uiState.crossSiteCompletedCount)
    }
    AnimatedVisibility(visible, enter = enter, exit = exit) {
        Column(Modifier.fillMaxWidth().testTag("cross_site_status_bar")) {
            RavenGroupedRow(
                title = filter?.site?.shortName ?: summary,
                value = uiState.crossSiteErrorCount.takeIf { it > 0 && filter == null }?.let {
                    stringResource(R.string.browse_search_status_issues, it)
                },
                showChevron = true,
                onClick = { expanded = true },
                modifier = Modifier.testTag("cross_site_progress_pill"),
                trailingContent = {
                    if (filter != null) {
                        RavenTextButton(
                            text = stringResource(R.string.browse_search_all_results),
                            onClick = { onToggleFilterSite(filter.site.id) },
                            size = RavenButtonSize.Small,
                            modifier = Modifier.testTag("cross_status_clear_filter"),
                        )
                    }
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = LocalRavenColors.current.hairline)
        }
    }
    if (expanded) {
        CrossSiteStatusSheet(
            uiState, onRetrySite, onLoadMoreSite,
            onFilter = { expanded = false; onToggleFilterSite(it) },
            onAuthenticate = { expanded = false; navigator.openSiteAccount(it) },
            onDismiss = { expanded = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CrossSiteStatusSheet(
    uiState: SearchUiState,
    onRetry: (SiteId) -> Unit,
    onLoadMore: (SiteId) -> Unit,
    onFilter: (SiteId) -> Unit,
    onAuthenticate: (SiteId) -> Unit,
    onDismiss: () -> Unit,
) {
    val (empty, active) = remember(uiState.crossSiteBuckets) {
        uiState.crossSiteBuckets.partition { it.status == CrossSiteStatus.EMPTY && !it.hasMore }
    }
    val commonError = remember(active) {
        active.filter { it.status == CrossSiteStatus.ERROR }.mapNotNull { it.errorMessage }
            .takeIf { it.size > 1 }?.distinct()?.singleOrNull()
    }
    var showEmpty by rememberSaveable { mutableStateOf(false) }
    RavenBottomSheet(
        title = stringResource(R.string.browse_search_status_title),
        subtitle = commonError ?: if (active.any { it.status == CrossSiteStatus.SUCCESS }) {
            stringResource(R.string.browse_search_status_hint)
        } else null,
        onDismissRequest = onDismiss,
    ) {
        LazyColumn(Modifier.fillMaxWidth().testTag("cross_site_status_sheet")) {
            items(active, key = { it.site.id.value }, contentType = { "site" }) { bucket ->
                val id = bucket.site.id
                CrossSiteStatusRow(
                    bucket, uiState.crossSiteFilterSiteId == id, commonError,
                    onFilter = { onFilter(id) }, onRetry = { onRetry(id) },
                    onAuthenticate = { onAuthenticate(id) }, onLoadMore = { onLoadMore(id) },
                )
                RavenGroupedDivider()
            }
            if (empty.isNotEmpty()) emptySiteRows(empty, showEmpty) { showEmpty = !showEmpty }
        }
    }
}

private fun LazyListScope.emptySiteRows(empty: List<CrossSiteBucketState>, expanded: Boolean, onToggle: () -> Unit) {
    item(key = "empty_toggle", contentType = "toggle") {
        RavenGroupedRow(
            title = stringResource(R.string.browse_search_no_results, empty.size),
            value = stringResource(if (expanded) R.string.browse_search_less else R.string.browse_search_expand),
            onClick = onToggle,
            modifier = Modifier.testTag("cross_status_empty_toggle"),
        )
    }
    if (expanded) {
        items(empty, key = { it.site.id.value }, contentType = { "empty" }) {
            RavenGroupedRow(title = it.site.shortName, modifier = Modifier.testTag("cross_status_${it.site.id.value}"))
        }
    }
}

@Composable
private fun CrossSiteStatusRow(
    bucket: CrossSiteBucketState,
    selected: Boolean,
    commonError: String?,
    onFilter: () -> Unit,
    onRetry: () -> Unit,
    onAuthenticate: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val action = mapOf(
        CrossSiteStatus.ERROR to onRetry,
        CrossSiteStatus.AUTH_REQUIRED to onAuthenticate,
        CrossSiteStatus.SUCCESS to onFilter,
    )[bucket.status]
    val count = stringResource(R.string.browse_search_result_count, bucket.items.size)
    val label = when (bucket.status) {
        CrossSiteStatus.ERROR -> stringResource(R.string.browse_search_retry)
        CrossSiteStatus.AUTH_REQUIRED -> stringResource(
            if (bucket.site.hasCapability(SiteCapability.AGE_CONFIRMATION)) R.string.browse_age_confirmation_label
            else R.string.browse_site_login_action,
        )
        else -> count.takeUnless { bucket.status == CrossSiteStatus.LOADING }
    }
    val subtitle = bucket.errorMessage?.takeIf { it.isNotBlank() && it != commonError }
        ?: bucket.fallbackHint?.let { stringResource(R.string.browse_search_fuzzy_hint, it) }
    RavenGroupedRow(
        title = bucket.site.shortName,
        subtitle = subtitle,
        value = label,
        icon = RavenIcons.Outlined.Check.takeIf { selected },
        iconTint = LocalRavenColors.current.crimson,
        onClick = action,
        modifier = Modifier.testTag("cross_status_${bucket.site.id.value}"),
        trailingContent = {
            if (bucket.status == CrossSiteStatus.LOADING || bucket.isLoadingMore) {
                RavenCircularProgress(size = 16.dp, strokeWidth = 1.6.dp, color = LocalRavenColors.current.crimson)
            } else if (bucket.hasMore) {
                RavenTextButton(
                    text = stringResource(R.string.browse_search_load_more),
                    onClick = onLoadMore,
                    size = RavenButtonSize.Small,
                    modifier = Modifier.testTag("cross_load_more_${bucket.site.id.value}"),
                )
            }
        },
    )
}
