package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenScrollLinkedTopScrim
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun HomeQuickPrefsSheetSlot(showQuickPrefsSheet: MutableState<Boolean>) {
    if (!showQuickPrefsSheet.value) return
    val quickPrefsModel = LocalSiteQuickPrefsProvider.current?.invoke() ?: return
    SiteQuickPrefsSheetHost(model = quickPrefsModel, onDismiss = { showQuickPrefsSheet.value = false })
}

@Composable
internal fun rememberHomeChrome(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
): HomeChromeState {
    val hasLanguageBar = uiState.supportsLanguageFilter && !uiState.usesCinemaLayout
    val hasKindSelector = uiState.mediaKinds.size >= 2
    val density = LocalDensity.current
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fallbackTopBarHeightDp = statusBarTopDp + 60.dp
    val fallbackFiltersHeightDp = 44.dp
    // Restore measured padding before the first layout so a shorter fallback
    // cannot clamp a saved position near the end of the feed.
    val measuredTopBarHeightPx = key(density, statusBarTopDp) {
        rememberSaveable { mutableIntStateOf(0) }
    }
    val measuredFiltersHeightPx = key(activeSite.id, hasLanguageBar, hasKindSelector, density) {
        rememberSaveable { mutableIntStateOf(0) }
    }
    val topBarHeightDp = if (measuredTopBarHeightPx.intValue > 0) {
        with(density) { measuredTopBarHeightPx.intValue.toDp() }
    } else {
        fallbackTopBarHeightDp
    }
    val filtersReservedHeightDp = if (!hasLanguageBar && !hasKindSelector) {
        0.dp
    } else if (measuredFiltersHeightPx.intValue > 0) {
        with(density) { measuredFiltersHeightPx.intValue.toDp() }
    } else {
        fallbackFiltersHeightDp
    }
    return HomeChromeState(measuredTopBarHeightPx, measuredFiltersHeightPx, topBarHeightDp + filtersReservedHeightDp)
}

internal class HomeChromeState(
    val measuredTopBarHeightPx: MutableIntState,
    val measuredFiltersHeightPx: MutableIntState,
    val reservedHeight: Dp,
)

@Composable
internal fun BoxScope.HomeTopBar(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    showQuickPrefsSheet: MutableState<Boolean>,
    chrome: HomeChromeState,
    languageBarVisible: Boolean,
    effectiveScrollFractionProvider: () -> Float,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter)
            .ravenScrollLinkedTopScrim(effectiveScrollFractionProvider),
    ) {
        RavenTopBar(
            titleContent = {
                Box(modifier = Modifier.testTag("site_switcher_pill")) {
                    RavenSiteSwitcherPill(
                        site = activeSite,
                        frosted = false,
                        onClick = actions.onOpenSiteSwitcher,
                    )
                }
            },
            actions = {
                HomeTopBarActions(activeSite, uiState.searchKind, navigator, safeCoverMode, onToggleSafeCoverMode) { showQuickPrefsSheet.value = true }
            },
            modifier = Modifier.onSizeChanged { size ->
                if (size.height > 0) {
                    chrome.measuredTopBarHeightPx.intValue = size.height
                }
            },
            style = RavenTopBarStyle(
                frostedFractionProvider = { 0f },
                showBottomHairline = false,
            ),
        )

        Column(Modifier.onSizeChanged { size ->
            if (size.height > chrome.measuredFiltersHeightPx.intValue) chrome.measuredFiltersHeightPx.intValue = size.height
        }) {
            BrowseMediaKindSelector(uiState.mediaKinds, uiState.mediaKind, actions.onSelectMediaKind)
            if (uiState.supportsLanguageFilter && !uiState.usesCinemaLayout) {
                RavenLanguageBar(
                    selected = uiState.comicLanguage,
                    onSelected = actions.onSelectLanguage,
                    visible = languageBarVisible,
                    modifier = Modifier.testTag("home_language_bar"),
                )
            }
        }
    }
}

@Composable
internal fun HomeTopBarActions(
    site: SiteDescriptor,
    searchKind: MediaKind?,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onQuickPreferences: () -> Unit,
) {
    if (rememberRavenWindowWidthDp() >= 600) {
        RavenIconButton(
            icon = RavenIcons.Outlined.History,
            contentDescription = "历史记录",
            onClick = navigator::openHistory,
            modifier = Modifier.testTag("home_history_button"),
        )
    }
    if (onToggleSafeCoverMode != null) BossKeyTopBarButton(safeCoverMode, onToggleSafeCoverMode)
    RavenIconButton(
        icon = RavenIcons.Outlined.Tune,
        onClick = onQuickPreferences,
        modifier = Modifier.testTag("home_site_functions_button"),
        contentDescription = "站点快捷偏好",
    )
    if (site.hasCapability(SiteCapability.SEARCH)) {
        RavenIconButton(
            icon = RavenIcons.Outlined.Search,
            onClick = { navigator.openHomeSearch(site.id, searchKind) },
            modifier = Modifier.testTag("home_search_button"),
            contentDescription = "搜索",
        )
    }
}
