package com.raven.app.feature.browse

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenGlassBackdropHost
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemaVideoHome(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    actions: HomeFeedActions,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val listState = key(activeSite.id) { rememberLazyListState() }
    RavenReselectScrollEffect(listState)
    val showQuickPrefsSheet = rememberSaveable { mutableStateOf(false) }
    val restoring = remember(activeSite.id) { mutableStateOf(false) }
    val isAudioSite = activeSite.primaryKind == MediaKind.AUDIO
    val showSiteSwitchCard = uiState.showSiteSwitchTutorial && !uiState.showHomeTutorial

    val chrome = rememberHomeChrome(uiState, activeSite)
    // Keyed on `listState` so switching sites (which rebuilds the state via `key(activeSite.id)`)
    // never leaves the top bar bound to the previous site's scroll position.
    val scrollFractionState = rememberRavenTopBarScrollFraction(listState, thresholdDp = 80.dp)
    val readScrollFraction: () -> Float = remember(scrollFractionState) { { scrollFractionState.value } }

    // Infinite scroll trigger when approaching bottom of primary stream.
    // Suppressed while a pagination error is showing so a failed page cannot be re-requested on
    // every effect restart; only the footer's explicit retry may try again.
    ObserveCinemaFeed(actions, uiState, activeSite, listState, restoring)
    val motionReduced by rememberUpdatedState(LocalMotionReduced.current)
    val onRestore = rememberHomePositionRestore(
        uiState, restoring, snackbarHostState, actions.onLoadNextPage,
        scrollTo = { if (motionReduced) listState.scrollToItem(it) else listState.animateScrollToItem(it) },
    ) { index, columns ->
        resolveCinemaRestoreTargetIndex(
            itemIndex = index,
            columns = columns,
            hasTopBanner = showSiteSwitchCard || uiState.restoredPosition != null,
            showHomeInlineGuide = uiState.showHomeInlineGuide,
            hasAccountShortcuts = uiState.hasAccountShortcuts,
            hasFeaturedSections = uiState.featuredSections.isNotEmpty(),
            sectionCount = uiState.sections.size,
        )
    }
    RavenGlassBackdropHost(
        modifier = Modifier.fillMaxSize(),
        content = {
            CinemaStream(
                actions, uiState, activeSite, navigator, listState,
                showSiteSwitchCard, isAudioSite, chrome.reservedHeight, onRestore,
            )
        },
        overlay = {
            HomeTopBar(
                actions, uiState, activeSite, navigator, safeCoverMode, onToggleSafeCoverMode,
                showQuickPrefsSheet, chrome, languageBarVisible = false, effectiveScrollFractionProvider = readScrollFraction,
            )
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 96.dp),
            )
        },
    )
    HomeQuickPrefsSheetSlot(showQuickPrefsSheet)
}

/** Computes the LazyColumn item index for restoring a cinema grid item, accounting for inline guide cards. */
internal fun resolveCinemaRestoreTargetIndex(
    itemIndex: Int,
    columns: Int,
    hasTopBanner: Boolean,
    showHomeInlineGuide: Boolean,
    hasAccountShortcuts: Boolean,
    hasFeaturedSections: Boolean,
    sectionCount: Int,
): Int {
    val safeCols = columns.coerceAtLeast(1)
    val headers = listOf(
        hasTopBanner,
        showHomeInlineGuide,
        hasAccountShortcuts,
        hasFeaturedSections,
    ).count { it }
    return 1 + headers + sectionCount + itemIndex / safeCols
}
