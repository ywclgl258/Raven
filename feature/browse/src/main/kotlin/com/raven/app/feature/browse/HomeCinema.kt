package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenScrollLinkedTopScrim
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenGlassBackdropHost
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

/** 影院式视频首页：全出血 Hero 轮播、继续观看、Top 10 与横向片单货架。从 `HomeScreen.kt` 拆出，包名与 `testTag` 契约不变。 */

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

    val activeHeroIndex = remember(activeSite.id) { mutableIntStateOf(0) }
    val heroAmbientTint = cinemaHeroAmbientTint(uiState, activeSite, safeCoverMode, activeHeroIndex)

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
            hasContinueWatching = uiState.continueWatching.isNotEmpty(),
            hasFeaturedSections = uiState.featuredSections.isNotEmpty(),
            sectionCount = uiState.sections.size,
        )
    }
    RavenGlassBackdropHost(
        modifier = Modifier.fillMaxSize(),
        content = {
            CinemaStream(
                actions, uiState, activeSite, navigator, listState, activeHeroIndex,
                showSiteSwitchCard, isAudioSite, heroAmbientTint, onRestore,
            )
        },
        overlay = {
            CinemaTopBar(
                actions, uiState, activeSite, navigator, safeCoverMode, onToggleSafeCoverMode,
                showQuickPrefsSheet, heroAmbientTint, readScrollFraction,
            )
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 96.dp),
            )
        },
    )
    HomeQuickPrefsSheetSlot(showQuickPrefsSheet)
}

@Composable
internal fun BoxScope.CinemaTopBar(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    showQuickPrefsSheet: MutableState<Boolean>,
    heroAmbientTint: Color,
    scrollFractionProvider: () -> Float,
) {
    val hasHero = uiState.heroItems.isNotEmpty()
    val hasSecondaryRow = uiState.mediaKinds.size >= 2
    val effectiveFraction: () -> Float = if (hasHero) scrollFractionProvider else { { 1f } }
    val showBottomHairline by remember(scrollFractionProvider, hasSecondaryRow) {
        derivedStateOf { !hasSecondaryRow && scrollFractionProvider() > 0.08f }
    }
    val pillFrosted by remember(scrollFractionProvider, hasHero) {
        derivedStateOf { hasHero && scrollFractionProvider() < 0.35f }
    }
    Column(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (hasSecondaryRow) Modifier.ravenScrollLinkedTopScrim(effectiveFraction) else Modifier),
    ) {
        RavenTopBar(
            titleContent = {
                Box(modifier = Modifier.testTag("site_switcher_pill")) {
                    RavenSiteSwitcherPill(
                        site = activeSite,
                        frosted = pillFrosted,
                        onClick = actions.onOpenSiteSwitcher,
                    )
                }
            },
            actions = {
                HomeTopBarActions(activeSite, uiState.searchKind, navigator, safeCoverMode, onToggleSafeCoverMode) { showQuickPrefsSheet.value = true }
            },
            style = RavenTopBarStyle(
                frostedFractionProvider = if (hasSecondaryRow) { { 0f } } else effectiveFraction,
                showBottomHairline = showBottomHairline,
                ambientTint = heroAmbientTint,
                ambientGlowAlpha = RavenMotion.clampAmbientGlowAlpha(0.14f),
            ),
        )
        BrowseMediaKindSelector(uiState.mediaKinds, uiState.mediaKind, actions.onSelectMediaKind)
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
    val colors = LocalRavenColors.current
    if (onToggleSafeCoverMode != null) {
        BossKeyTopBarButton(
            safeCoverMode = safeCoverMode,
            onToggle = onToggleSafeCoverMode,
        )
    }
    RavenIconButton(
        onClick = onQuickPreferences,
        modifier = Modifier.testTag("home_site_functions_button"),
        contentDescription = "站点快捷偏好",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Tune,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
    if (!site.hasCapability(SiteCapability.SEARCH)) return
    RavenIconButton(
        onClick = { navigator.openHomeSearch(site.id, searchKind) },
        modifier = Modifier.testTag("home_search_button"),
        contentDescription = "搜索",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Search,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Computes the LazyColumn item index for restoring a cinema grid item, accounting for inline guide cards. */
internal fun resolveCinemaRestoreTargetIndex(
    itemIndex: Int,
    columns: Int,
    hasTopBanner: Boolean,
    showHomeInlineGuide: Boolean,
    hasContinueWatching: Boolean,
    hasFeaturedSections: Boolean,
    sectionCount: Int,
): Int {
    val safeCols = columns.coerceAtLeast(1)
    val headers = listOf(
        hasTopBanner,
        showHomeInlineGuide,
        hasContinueWatching,
        hasFeaturedSections,
    ).count { it }
    return 2 + headers + sectionCount + itemIndex / safeCols
}
