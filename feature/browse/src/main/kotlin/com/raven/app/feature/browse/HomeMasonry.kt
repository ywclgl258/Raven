package com.raven.app.feature.browse

import com.raven.app.core.model.FeedSection
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenScrollLinkedTopScrim
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenGlassBackdropHost
import com.raven.app.core.model.SiteDescriptor

/** 漫画/连载漫画/写真/音声全比例瀑布流首页：自适应列宽、置顶续读与多本继续阅读。 */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryMasonryHome(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    actions: HomeFeedActions,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val gridState = key(activeSite.id, uiState.comicLanguage) { rememberLazyStaggeredGridState() }
    RavenReselectScrollEffect(gridState)
    val showQuickPrefsSheet = rememberSaveable { mutableStateOf(false) }
    val restoring = remember(activeSite.id, uiState.comicLanguage) { mutableStateOf(false) }
    val aspectRatioCache = remember(activeSite.id) { LinkedHashMap<String, Float>() }
    val showSiteSwitchCard = uiState.showSiteSwitchTutorial && !uiState.showHomeTutorial
    val sectionPreviews = remember(uiState.sections, uiState.primaryFeedRequest, uiState.followedUpdates) {
        val updates = uiState.followedUpdates.takeIf { it.isNotEmpty() }?.let {
            FeedSection(id = "local_follow_updates", title = "本地追更 · 未读章节", items = it)
        }
        listOfNotNull(updates) + uiState.sections.filterNot { !it.isRanked && it.seeAllRequest != null && it.seeAllRequest == uiState.primaryFeedRequest }
    }

    // Collapsible language bar state driven by vertical scroll direction; reset when switching language
    val languageBarVisible = rememberGalleryLanguageBarVisible(uiState, activeSite, gridState)

    // Infinite scroll trigger. Suppressed while a pagination error is showing so the failed page is
    // not re-requested on every recomposition arrow; only the footer retry button requests again.
    ObserveGalleryFeed(actions, uiState, activeSite, gridState, restoring)
    val motionReduced by rememberUpdatedState(LocalMotionReduced.current)
    val onRestore = rememberHomePositionRestore(uiState, restoring, snackbarHostState, actions.onLoadNextPage,
        scrollTo = { if (motionReduced) gridState.scrollToItem(it) else gridState.animateScrollToItem(it) },
    ) { index, _ ->
        val hasReadingResume = if (uiState.isAudioHome) uiState.continueWatching.isNotEmpty()
            else uiState.resumeReading != null || uiState.continueReading.size > 1
        resolveGalleryRestoreTargetIndex(
            itemIndex = index,
            hasTopBanner = showSiteSwitchCard || uiState.restoredPosition != null,
            showHomeInlineGuide = uiState.showHomeInlineGuide,
            hasReadingResume = hasReadingResume,
            hasFeaturedSections = uiState.featuredSections.isNotEmpty(),
            sectionCount = sectionPreviews.size,
            hasHero = uiState.heroItems.isNotEmpty(),
        )
    }
    val chrome = rememberGalleryChrome(uiState, activeSite)

    val galleryStage = uiState.homeStreamStage(uiState.primaryItems.isEmpty() && sectionPreviews.isEmpty())
    val scrollFractionState = rememberRavenTopBarScrollFraction(gridState, thresholdDp = 56.dp)
    val effectiveScrollFractionProvider: () -> Float = remember(scrollFractionState, galleryStage) {
        { if (galleryStage == HomeStreamStage.CONTENT) scrollFractionState.value else 0f }
    }

    RavenGlassBackdropHost(
        modifier = Modifier.fillMaxSize(),
        content = {
            GalleryStream(
                actions, uiState, activeSite, navigator, gridState, showSiteSwitchCard, galleryStage,
                aspectRatioCache, chrome, onRestore, sectionPreviews,
            )
        },
        overlay = {
            GalleryTopBar(
                actions, uiState, activeSite, navigator, safeCoverMode, onToggleSafeCoverMode,
                showQuickPrefsSheet, chrome, languageBarVisible, effectiveScrollFractionProvider,
            )
        },
    )
    HomeQuickPrefsSheetSlot(showQuickPrefsSheet)
}

@Composable
internal fun HomeQuickPrefsSheetSlot(showQuickPrefsSheet: MutableState<Boolean>) {
    if (!showQuickPrefsSheet.value) return
    val quickPrefsModel = LocalSiteQuickPrefsProvider.current?.invoke() ?: return
    SiteQuickPrefsSheetHost(model = quickPrefsModel, onDismiss = { showQuickPrefsSheet.value = false })
}

@Composable
internal fun rememberGalleryChrome(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
): GalleryChromeState {
    val density = LocalDensity.current
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fallbackTopBarHeightDp = statusBarTopDp + 60.dp
    val fallbackLanguageBarHeightDp = 44.dp
    // Restore the measured padding before the grid's first layout so a shorter fallback
    // cannot clamp a saved position near the end of the feed.
    val measuredTopBarHeightPx = key(density, statusBarTopDp) {
        rememberSaveable { mutableIntStateOf(0) }
    }
    val measuredLanguageBarHeightPx = key(activeSite.id, uiState.supportsLanguageFilter, density) {
        rememberSaveable { mutableIntStateOf(0) }
    }
    val topBarHeightDp = if (measuredTopBarHeightPx.intValue > 0) {
        with(density) { measuredTopBarHeightPx.intValue.toDp() }
    } else {
        fallbackTopBarHeightDp
    }
    val languageBarReservedHeightDp = if (!uiState.supportsLanguageFilter && uiState.mediaKinds.isEmpty()) {
        0.dp
    } else if (measuredLanguageBarHeightPx.intValue > 0) {
        with(density) { measuredLanguageBarHeightPx.intValue.toDp() }
    } else {
        fallbackLanguageBarHeightDp
    }
    val topChromeReservedHeightDp = topBarHeightDp + languageBarReservedHeightDp
    return GalleryChromeState(measuredTopBarHeightPx, measuredLanguageBarHeightPx, topChromeReservedHeightDp)
}

internal class GalleryChromeState(
    val measuredTopBarHeightPx: MutableIntState,
    val measuredLanguageBarHeightPx: MutableIntState,
    val reservedHeight: Dp,
)

@Composable
internal fun BoxScope.GalleryTopBar(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    showQuickPrefsSheet: MutableState<Boolean>,
    chrome: GalleryChromeState,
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
            if (size.height > chrome.measuredLanguageBarHeightPx.intValue) chrome.measuredLanguageBarHeightPx.intValue = size.height
        }) {
            BrowseMediaKindSelector(uiState.mediaKinds, uiState.mediaKind, actions.onSelectMediaKind)
            if (uiState.supportsLanguageFilter) {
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

/** Computes the LazyStaggeredGrid item index for restoring a masonry item, accounting for inline guide cards. */
internal fun resolveGalleryRestoreTargetIndex(
    itemIndex: Int,
    hasTopBanner: Boolean,
    showHomeInlineGuide: Boolean,
    hasReadingResume: Boolean,
    hasFeaturedSections: Boolean,
    sectionCount: Int,
    hasHero: Boolean = false,
): Int {
    val headers = listOf(
        hasHero,
        hasTopBanner,
        showHomeInlineGuide,
        hasReadingResume,
        hasFeaturedSections,
    ).count { it }
    return itemIndex + headers + sectionCount
}
