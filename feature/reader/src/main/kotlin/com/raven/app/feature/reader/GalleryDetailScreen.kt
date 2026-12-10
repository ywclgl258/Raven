package com.raven.app.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.TagRef

internal const val INITIAL_PREVIEW_PAGE_LIMIT = 60

/** Tag sheet copy payload: readable translated label, with raw label / slug fallbacks. */
internal fun tagClipboardText(translatedLabel: String, tag: TagRef): String =
    translatedLabel.trim().ifBlank { tag.label.trim() }.ifBlank { tag.slug.trim() }

/** Author sheet copy payload: display name, with the stable author id as fallback. */
internal fun authorClipboardText(author: AuthorRef): String =
    author.name.trim().ifBlank { author.id.trim() }

/**
 * Full Raven Obsidian × Apple HIG Gallery Detail screen supporting online & local books,
 * auth-gated sites (e.g., ExHentai), selective page download sheet, embedded videos
 * (e.g., Cosplaytele Cossora HLS), translated tags with long-press actions, page bookmarks,
 * and tap-to-jump preview thumbnails.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GalleryDetailScreen(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    modifier: Modifier = Modifier,
    parent: RavenRoute.ReaderParent? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { galleryDetailActions(viewModel) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val copyToClipboard = rememberGalleryClipboard(snackbarHostState)
    val showAllPreviewPagesState = rememberSaveable(uiState.siteId.value, uiState.mediaId) {
        mutableStateOf(false)
    }

    GalleryDetailEffects(navigator, uiState, actions, snackbarHostState, context)

    GalleryDetailScaffold(
        modifier = modifier,
        navigator = navigator,
        parent = parent,
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        showAllPreviewPagesState = showAllPreviewPagesState,
        actions = actions,
    )

    GalleryDetailModals(navigator, uiState, copyToClipboard, actions)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GalleryDetailScaffold(
    modifier: Modifier,
    navigator: ReaderNavigator,
    parent: RavenRoute.ReaderParent?,
    uiState: GalleryDetailUiState,
    snackbarHostState: SnackbarHostState,
    showAllPreviewPagesState: MutableState<Boolean>,
    actions: GalleryDetailActions,
) {
    val colors = LocalRavenColors.current
    val detail = uiState.detail
    val motionReduced = LocalMotionReduced.current
    val density = LocalDensity.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val measuredTopBarHeightDpState = remember { mutableStateOf(0.dp) }
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }
    val listState = rememberLazyListState()
    val leftPaneScrollState = rememberScrollState()
    val scrollFrostedFraction = rememberGalleryScrollFrostedFraction(listState, leftPaneScrollState)
    val resolvedAmbientTintState = remember(uiState.siteId.value, uiState.mediaId) {
        mutableStateOf<Color?>(null)
    }
    var resolvedAmbientTint by resolvedAmbientTintState
    val topBarAmbientTint = rememberGalleryTopBarAmbientTint(resolvedAmbientTint, motionReduced, colors.crimson)
    val stageKey = when {
        uiState.isLoading && detail == null -> 0
        uiState.authRequired -> 1
        detail == null -> 2
        else -> 3
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag(ReaderTestTags.GALLERY_DETAIL_SCREEN),
    ) {
        GalleryDetailTopAmbilight(
            tint = resolvedAmbientTint,
            topInset = statusBarTop,
            scrollFraction = scrollFrostedFraction,
        )

        GalleryDetailStage(
            navigator = navigator,
            parent = parent,
            uiState = uiState,
            detail = detail,
            listState = listState,
            leftPaneScrollState = leftPaneScrollState,
            topBarClearance = topBarClearance,
            stageKey = stageKey,
            showAllPreviewPagesState = showAllPreviewPagesState,
            resolvedAmbientTintState = resolvedAmbientTintState,
            actions = actions,
        )

        GalleryExportStatus(uiState, snackbarHostState)

        GalleryDetailTopBar(
            navigator = navigator,
            uiState = uiState,
            density = density,
            topBarAmbientTint = topBarAmbientTint,
            scrollFrostedFraction = scrollFrostedFraction,
            stageKey = stageKey,
            colors = colors,
            measuredTopBarHeightDpState = measuredTopBarHeightDpState,
            resolvedAmbientTintState = resolvedAmbientTintState,
            actions = actions,
        )
    }
}

/** Blends the header list scroll with the wide-pane left column scroll into one frosted fraction. */
@Composable
private fun rememberGalleryScrollFrostedFraction(
    listState: LazyListState,
    leftPaneScrollState: ScrollState,
): Float {
    val listFrostedFraction by rememberRavenTopBarScrollFraction(listState = listState)
    val scrollThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    val combined by remember(listState, leftPaneScrollState, scrollThresholdPx) {
        derivedStateOf {
            val leftFraction = if (scrollThresholdPx > 0f) {
                (leftPaneScrollState.value.toFloat() / scrollThresholdPx).coerceIn(0f, 1f)
            } else {
                0f
            }
            maxOf(listFrostedFraction, leftFraction)
        }
    }
    return combined
}

/** Animates the top-bar ambient tint toward the resolved cover tint, falling back to the brand accent. */
@Composable
private fun rememberGalleryTopBarAmbientTint(
    resolvedTint: Color?,
    motionReduced: Boolean,
    fallbackTint: Color,
): Color {
    val tint by animateColorAsState(
        targetValue = resolvedTint ?: fallbackTint,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "galleryDetailTopBarAmbientTint",
    )
    return tint
}
