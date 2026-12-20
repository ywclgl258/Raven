package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun SearchModeHeader(
    mode: SearchMode,
    onSelectMode: (SearchMode) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onOpenLink: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    onEditControls: (() -> Unit)?,
    resultContext: String = "",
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
        val tabs = maxOf(232.dp, tabWidth)
        val showContext = resultContext.isNotBlank() && maxWidth >= tabs + 184.dp + 48.dp * buttons
        Column {
            RavenTopBar(
                navigationIcon = onNavigateBack?.let { { SearchBackButton(it) } },
                title = if (stacked) stringResource(R.string.browse_search_title) else null,
                titleContent = if (stacked) null else ({
                    SearchTabsAndContext(mode, select, tabs, resultContext, onEditControls.takeIf { showContext })
                }),
                actions = {
                    if (onToggleSafeCoverMode != null) BossKeyTopBarButton(safeCoverMode, onToggleSafeCoverMode)
                    if (onEditControls != null && !showContext) {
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
private fun SearchTabsAndContext(
    mode: SearchMode,
    select: (SearchMode) -> Unit,
    tabsWidth: Dp,
    context: String,
    onEdit: (() -> Unit)?,
) {
    val reduced = LocalMotionReduced.current
    val edit = stringResource(R.string.browse_search_edit)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SearchModeTabs(mode, select, Modifier.widthIn(max = tabsWidth))
        AnimatedVisibility(
            visible = onEdit != null,
            enter = RavenMotion.overlayFadeEnter(reduced),
            exit = RavenMotion.overlayFadeExit(reduced),
        ) {
            RavenCompactActionPill(
                text = context,
                leadingIcon = RavenIcons.Outlined.Search,
                onClick = { onEdit?.invoke() },
                modifier = Modifier.widthIn(max = 280.dp).testTag("search_edit_button")
                    .semantics { contentDescription = edit },
            )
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
internal fun SearchEntry(
    uiState: SearchUiState,
    queryActions: SearchQueryActions,
    overlays: SearchOverlays,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val queryFocus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        if (overlays.queryFocusRequested) {
            LaunchedEffect(queryFocus) {
                if (queryFocus.requestFocus()) keyboard?.show()
                overlays.queryFocusRequested = false
            }
        }
        val inline = maxWidth >= 600.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!inline) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchQueryField(queryActions, uiState, queryFocus)
                }
            }
            SearchScopeControls(uiState, queryActions.takeIf { inline }, queryFocus, overlays::open)
        }
    }
}

@Composable
private fun RowScope.SearchQueryField(
    queryActions: SearchQueryActions,
    uiState: SearchUiState,
    queryFocus: FocusRequester?,
) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        queryActions.onSubmitSearch()
    }
    RavenSearchField(
        query = uiState.query,
        focusRequester = queryFocus,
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

@Composable
internal fun SearchScopeControls(
    uiState: SearchUiState,
    inlineQuery: SearchQueryActions? = null,
    queryFocus: FocusRequester? = null,
    onOpen: (SearchOverlay) -> Unit,
) {
    val focus = LocalFocusManager.current
    val open: (SearchOverlay) -> Unit = {
        focus.clearFocus()
        onOpen(it)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val source = if (inlineQuery != null) Modifier.widthIn(max = 160.dp) else Modifier.weight(1f)
        Box(source) {
            if (uiState.mode == SearchMode.CROSS_SITE) {
                CrossSiteSourcesButton(uiState.selectedCrossSiteIds.size, uiState.searchableSites.size) {
                    open(SearchOverlay.Sources)
                }
            } else {
                uiState.activeSite?.let { site ->
                    SearchSitePill(site) { open(SearchOverlay.Sites) }
                }
            }
        }
        if (inlineQuery != null) SearchQueryField(inlineQuery, uiState, queryFocus)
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

@Composable
internal fun SearchSitePill(site: SiteDescriptor, onClick: () -> Unit) {
    RavenSiteSwitcherPill(site = site, onClick = onClick, modifier = Modifier.testTag("site_switcher_pill"))
}
