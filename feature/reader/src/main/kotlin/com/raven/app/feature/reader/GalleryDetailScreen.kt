package com.raven.app.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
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
    val colors = LocalRavenColors.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val copyToClipboard = rememberGalleryClipboard(snackbarHostState)
    val showAllPreviewPagesState = rememberSaveable(uiState.siteId.value, uiState.mediaId) {
        mutableStateOf(false)
    }

    GalleryDetailEffects(viewModel, navigator, uiState, snackbarHostState, context)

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
    val listFrostedFraction by rememberRavenTopBarScrollFraction(listState = listState)
    val scrollThresholdPx = with(density) { 72.dp.toPx() }
    val scrollFrostedFraction by remember(listState, leftPaneScrollState, scrollThresholdPx) {
        derivedStateOf {
            val leftFraction = if (scrollThresholdPx > 0f) {
                (leftPaneScrollState.value.toFloat() / scrollThresholdPx).coerceIn(0f, 1f)
            } else {
                0f
            }
            maxOf(listFrostedFraction, leftFraction)
        }
    }
    val resolvedAmbientTintState = remember(uiState.siteId.value, uiState.mediaId) {
        mutableStateOf<Color?>(null)
    }
    var resolvedAmbientTint by resolvedAmbientTintState
    val topBarAmbientTint by animateColorAsState(
        targetValue = resolvedAmbientTint ?: colors.crimson,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "galleryDetailTopBarAmbientTint",
    )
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
        GalleryDetailStage(
            viewModel, navigator, parent, uiState, detail, listState, leftPaneScrollState,
            topBarClearance, stageKey, showAllPreviewPagesState, resolvedAmbientTintState,
        )

            GalleryExportStatus(uiState, snackbarHostState)

        GalleryDetailTopBar(
            viewModel, navigator, uiState, density, topBarAmbientTint, scrollFrostedFraction,
            stageKey, colors, measuredTopBarHeightDpState, resolvedAmbientTintState,
        )
    }

    GalleryDetailModals(viewModel, navigator, uiState, copyToClipboard)
}
