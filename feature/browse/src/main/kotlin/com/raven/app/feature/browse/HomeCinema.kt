package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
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
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.MediaKind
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
    val showQuickPrefsSheet = rememberSaveable { mutableStateOf(false) }
    val restoring = remember(activeSite.id) { mutableStateOf(false) }
    val dismissedLimitedNotice = rememberSaveable(activeSite.id.value) { mutableStateOf(false) }
    val isAudioSite = activeSite.primaryKind == MediaKind.AUDIO
    val showSiteSwitchCard = uiState.showSiteSwitchTutorial && !uiState.showHomeTutorial
    val showLimitedNotice = uiState.showLimitedTagBlockNotice && !dismissedLimitedNotice.value

    val activeHeroIndex = remember(activeSite.id) { mutableIntStateOf(0) }
    val heroAmbientTint = cinemaHeroAmbientTint(uiState, activeSite, safeCoverMode, activeHeroIndex)

    // Keyed on `listState` so switching sites (which rebuilds the state via `key(activeSite.id)`)
    // never leaves the top bar bound to the previous site's scroll position.
    val scrollFraction by rememberRavenTopBarScrollFraction(listState, thresholdDp = 80.dp)

    // Infinite scroll trigger when approaching bottom of primary stream.
    // Suppressed while a pagination error is showing so a failed page cannot be re-requested on
    // every effect restart; only the footer's explicit retry may try again.
    ObserveCinemaFeed(actions, uiState, activeSite, listState, restoring)
    val motionReduced by rememberUpdatedState(LocalMotionReduced.current)
    val onRestore = rememberHomePositionRestore(
        uiState, restoring, snackbarHostState, actions.onLoadNextPage,
        scrollTo = { if (motionReduced) listState.scrollToItem(it) else listState.animateScrollToItem(it) },
    ) { index, columns ->
        val headers = listOf(showSiteSwitchCard, showLimitedNotice, uiState.restoredPosition != null,
            uiState.continueWatching.isNotEmpty()).count { it }
        2 + headers + uiState.sections.size + index / columns
    }
    Box(modifier = Modifier.fillMaxSize()) {
        CinemaStream(
            actions, uiState, activeSite, navigator, listState, activeHeroIndex,
            dismissedLimitedNotice, showSiteSwitchCard, showLimitedNotice, isAudioSite,
            heroAmbientTint, onRestore,
        )

        // Floating frosted top bar overlaying the full-bleed Hero Banner cleanly
        CinemaTopBar(
            actions, uiState, activeSite, navigator, safeCoverMode, onToggleSafeCoverMode,
            showQuickPrefsSheet, heroAmbientTint, scrollFraction,
        )

        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }

    if (showQuickPrefsSheet.value) {
        SiteQuickPrefsSheetHost(
            siteId = activeSite.id,
            navigator = navigator,
            onDismiss = { showQuickPrefsSheet.value = false },
        )
    }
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
    scrollFraction: Float,
) {
    RavenTopBar(
        frostedFraction = if (uiState.heroItems.isEmpty()) 1f else scrollFraction,
        showBottomHairline = scrollFraction > 0.08f,
        ambientTint = heroAmbientTint,
        ambientGlowAlpha = RavenMotion.clampAmbientGlowAlpha(0.14f),
        titleContent = {
            Box(modifier = Modifier.testTag("site_switcher_pill")) {
                RavenSiteSwitcherPill(
                    site = activeSite,
                    frosted = scrollFraction < 0.35f && uiState.heroItems.isNotEmpty(),
                    onClick = actions.onOpenSiteSwitcher,
                )
            }
        },
        actions = {
            HomeTopBarActions(navigator, safeCoverMode, onToggleSafeCoverMode) { showQuickPrefsSheet.value = true }
        },
        modifier = Modifier.align(Alignment.TopCenter),
    )
}

@Composable
internal fun HomeTopBarActions(
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onQuickPreferences: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val colors = LocalRavenColors.current
    if (onToggleSafeCoverMode != null) {
        BossKeyTopBarButton(
            safeCoverMode = safeCoverMode,
            onToggle = onToggleSafeCoverMode,
        )
    }
    IconButton(
        onClick = {
            feedback.perform(RavenFeedbackEffect.TAP)
            onQuickPreferences()
        },
        modifier = Modifier.testTag("home_site_functions_button"),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Tune,
            contentDescription = "站点快捷偏好",
            tint = colors.inkPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
    IconButton(
        onClick = {
            feedback.perform(RavenFeedbackEffect.TAP)
            navigator.openSearch()
        },
        modifier = Modifier.testTag("home_search_button"),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Search,
            contentDescription = "搜索",
            tint = colors.inkPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}
