package com.raven.app.feature.browse

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenGlassBackdropHost
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.SiteDescriptor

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
        resolveGalleryRestoreTargetIndex(
            itemIndex = index,
            hasTopBanner = showSiteSwitchCard || uiState.restoredPosition != null,
            showHomeInlineGuide = uiState.showHomeInlineGuide,
            hasAccountShortcuts = uiState.hasAccountShortcuts,
            hasFeaturedSections = uiState.featuredSections.isNotEmpty(),
            sectionCount = sectionPreviews.size,
        )
    }
    val chrome = rememberHomeChrome(uiState, activeSite)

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
            HomeTopBar(
                actions, uiState, activeSite, navigator, safeCoverMode, onToggleSafeCoverMode,
                showQuickPrefsSheet, chrome, languageBarVisible, effectiveScrollFractionProvider,
            )
        },
    )
    HomeQuickPrefsSheetSlot(showQuickPrefsSheet)
}

/** Computes the LazyStaggeredGrid item index for restoring a masonry item, accounting for inline guide cards. */
internal fun resolveGalleryRestoreTargetIndex(
    itemIndex: Int,
    hasTopBanner: Boolean,
    showHomeInlineGuide: Boolean,
    hasAccountShortcuts: Boolean,
    hasFeaturedSections: Boolean,
    sectionCount: Int,
): Int {
    val headers = listOf(
        hasTopBanner,
        showHomeInlineGuide,
        hasAccountShortcuts,
        hasFeaturedSections,
    ).count { it }
    return itemIndex + headers + sectionCount
}
