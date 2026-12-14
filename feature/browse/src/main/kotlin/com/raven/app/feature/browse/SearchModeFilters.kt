package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor

@Composable
private fun SearchScopeChip(scope: SearchScope, selectedScope: SearchScope, onSelectScope: (SearchScope) -> Unit) {
    RavenFilterChip(
        label = scope.displayLabel(),
        selected = selectedScope == scope,
        onClick = { onSelectScope(scope) },
        modifier = Modifier.testTag("search_scope_${scope.name.lowercase()}"),
    )
}

@Composable
internal fun SearchFiltersButton(uiState: SearchUiState, onClick: () -> Unit) {
    val isSingleSite = uiState.mode == SearchMode.SINGLE_SITE
    val filterCount = if (isSingleSite) uiState.activeAdvancedFilterCount else uiState.dateFilterCount
    val sortCount = if (uiState.sort != uiState.nativeSorts.firstOrNull()) 1 else 0
    val scopeCount = if (isSingleSite && uiState.scope != uiState.supportedScopes.firstOrNull()) 1 else 0
    val count = filterCount + sortCount + scopeCount
    RavenFilterChip(
        label = if (count == 0) stringResource(R.string.browse_search_filters) else {
            stringResource(R.string.browse_search_filters_count, count)
        },
        leadingIcon = RavenIcons.Outlined.Tune,
        selected = count > 0,
        onClick = onClick,
        modifier = Modifier.testTag("search_filters_button"),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchFiltersSheet(
    uiState: SearchUiState,
    queryActions: SearchQueryActions,
    activeSite: SiteDescriptor?,
    onOpenEditor: (SearchOverlay) -> Unit,
    onDismiss: () -> Unit,
) {
    val isSingleSite = uiState.mode == SearchMode.SINGLE_SITE
    RavenBottomSheet(
        title = stringResource(R.string.browse_search_filters_title),
        onDismissRequest = onDismiss,
    ) {
        RavenGroupedSection(
            modifier = Modifier.verticalScroll(rememberScrollState()).testTag("search_filters_sheet"),
        ) {
            val sortKind = if (isSingleSite) uiState.mediaKind ?: activeSite?.primaryKind else null
            SearchFilterEditorRow(R.string.browse_search_filter_sort, uiState.sort.displayLabel(sortKind),
                "search_sort_chip", onClick = { onOpenEditor(SearchOverlay.Sort) })
            RavenGroupedDivider()
            SearchFilterEditorRow(R.string.browse_search_filter_date, uiState.advancedFilters.publishedDateSummary(),
                "search_date_chip", onClick = { onOpenEditor(SearchOverlay.DateRange) })
            if (isSingleSite) {
                SingleSiteFilterSheetRows(uiState, queryActions, onOpenEditor, onDismiss)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SingleSiteFilterSheetRows(
    uiState: SearchUiState,
    queryActions: SearchQueryActions,
    onOpenEditor: (SearchOverlay) -> Unit,
    onDismiss: () -> Unit,
) {
    if (uiState.hasAdvancedFilterSupport) {
        RavenGroupedDivider()
        val count = uiState.activeAdvancedFilterCount - uiState.dateFilterCount
        SearchFilterEditorRow(
            title = R.string.browse_search_filter_advanced,
            subtitle = count.takeIf { it > 0 }?.let { stringResource(R.string.browse_search_filters_selected, it) },
            tag = "search_advanced_filter_button",
            onClick = { onOpenEditor(SearchOverlay.Advanced) },
        )
    }
    if (uiState.supportedScopes.size > 1) {
        RavenGroupedDivider()
        RavenGroupedRow(title = stringResource(R.string.browse_search_filter_scope))
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            uiState.supportedScopes.forEach { scope ->
                SearchScopeChip(scope, uiState.scope) {
                    queryActions.onSelectScope(it)
                    onDismiss()
                }
            }
        }
    }
    if (uiState.supportsExcludeTags) {
        RavenGroupedDivider()
        RavenGroupedRow(
            title = stringResource(R.string.browse_search_filter_exclude),
            onClick = {
                queryActions.onQueryChange(appendExcludeTagToken(uiState.query))
                onDismiss()
            },
            modifier = Modifier.testTag("search_exclude_syntax_chip"),
        )
    }
}

@Composable
private fun SearchFilterEditorRow(title: Int, subtitle: String?, tag: String, onClick: () -> Unit) {
    RavenGroupedRow(
        title = stringResource(title),
        subtitle = subtitle,
        showChevron = true,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

private val SearchUiState.dateFilterCount: Int get() = if (advancedFilters.hasDateFilter) 1 else 0

@Composable
private fun AdvancedSearchFilters.publishedDateSummary(): String {
    val from = publishedFrom?.takeIf(String::isNotBlank)
    val to = publishedTo?.takeIf(String::isNotBlank)
    return if (from != null) {
        if (to == null) stringResource(R.string.browse_search_filter_since, from)
        else stringResource(R.string.browse_search_filter_between, from, to)
    } else {
        if (to == null) stringResource(R.string.browse_search_filter_any_date)
        else stringResource(R.string.browse_search_filter_until, to)
    }
}
