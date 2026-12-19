package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun SearchModeHeader(
    mode: SearchMode,
    onSelectMode: (SearchMode) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onOpenLink: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    onEditControls: (() -> Unit)?,
) {
    val focus = LocalFocusManager.current
    val select: (SearchMode) -> Unit = {
        focus.clearFocus()
        onSelectMode(it)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val buttons = 1 + listOfNotNull(onToggleSafeCoverMode, onNavigateBack, onEditControls).size
        val tabWidth = 168.dp * LocalDensity.current.fontScale
        val stacked = maxWidth < tabWidth + 32.dp + 48.dp * buttons
        Column {
            RavenTopBar(
                navigationIcon = onNavigateBack?.let { { SearchBackButton(it) } },
                title = if (stacked) stringResource(R.string.browse_search_title) else null,
                titleContent = if (stacked) null else ({
                    SearchModeTabs(mode, select, Modifier.widthIn(max = maxOf(232.dp, tabWidth)))
                }),
                actions = {
                    if (onToggleSafeCoverMode != null) BossKeyTopBarButton(safeCoverMode, onToggleSafeCoverMode)
                    if (onEditControls != null) {
                        RavenIconButton(
                            icon = RavenIcons.Outlined.Search,
                            contentDescription = stringResource(R.string.browse_search_edit),
                            onClick = onEditControls,
                            modifier = Modifier.testTag("search_edit_button"),
                        )
                    }
                    RavenIconButton(
                        icon = RavenIcons.Outlined.Link,
                        contentDescription = stringResource(R.string.browse_search_link),
                        onClick = {
                            focus.clearFocus()
                            onOpenLink()
                        },
                        modifier = Modifier.testTag("search_open_link_button"),
                    )
                },
                style = RavenTopBarStyle(applyStatusBarsPadding = false, showBottomHairline = false, frosted = true),
            )
            if (stacked) SearchModeTabs(mode, select, Modifier.padding(horizontal = 12.dp))
        }
    }
}

@Composable
internal fun SearchBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    RavenIconButton(
        icon = RavenIcons.AutoMirrored.ArrowBack,
        contentDescription = stringResource(R.string.browse_search_back),
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
internal fun SearchQueryField(
    queryActions: SearchQueryActions,
    uiState: SearchUiState,
) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        queryActions.onSubmitSearch()
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSearchField(
            query = uiState.query,
            onQueryChange = queryActions.onQueryChange,
            onSearch = { text ->
                if (text != uiState.query) queryActions.onQueryChange(text)
                submit()
            },
            onClear = queryActions.onClearQuery,
            placeholder = if (uiState.mode == SearchMode.CROSS_SITE) {
                stringResource(R.string.browse_search_cross_hint, uiState.selectedCrossSiteIds.size)
            } else {
                uiState.queryHint ?: stringResource(R.string.browse_search_query_hint)
            },
            modifier = Modifier.weight(1f).testTag("search_query_field"),
        )
        if (uiState.query.isNotBlank() || uiState.activeAdvancedFilterCount > 0) {
            RavenPrimaryButton(
                text = stringResource(R.string.browse_search_title),
                onClick = submit,
                enabled = uiState.mode != SearchMode.CROSS_SITE || uiState.selectedCrossSiteIds.isNotEmpty(),
                modifier = Modifier.testTag("search_submit_button"),
            )
        }
    }
}

@Composable
internal fun SearchScopeControls(uiState: SearchUiState, onOpen: (SearchOverlay) -> Unit) {
    val focus = LocalFocusManager.current
    val open: (SearchOverlay) -> Unit = {
        focus.clearFocus()
        onOpen(it)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (uiState.mode == SearchMode.CROSS_SITE) {
                CrossSiteSourcesButton(uiState.selectedCrossSiteIds.size, uiState.searchableSites.size) {
                    open(SearchOverlay.Sources)
                }
            } else {
                uiState.activeSite?.let { site ->
                    RavenSiteSwitcherPill(
                        site = site,
                        onClick = { open(SearchOverlay.Sites) },
                        modifier = Modifier.testTag("site_switcher_pill"),
                    )
                }
            }
        }
        if (uiState.canSaveCurrentSearch) {
            RavenIconButton(
                icon = RavenIcons.Outlined.BookmarkBorder,
                contentDescription = stringResource(R.string.browse_search_save),
                onClick = { open(SearchOverlay.SaveSearch) },
                modifier = Modifier.testTag("search_save_button"),
            )
        }
        SearchFiltersButton(uiState, onClick = { open(SearchOverlay.Filters) })
    }
}
