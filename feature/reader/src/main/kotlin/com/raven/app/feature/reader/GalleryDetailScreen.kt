package com.raven.app.feature.reader

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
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

/** 图集详情页，支持单本跳页、连载选章与离线阅读。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GalleryDetailScreen(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    modifier: Modifier = Modifier,
    parent: RavenRoute.ReaderParent? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (uiState.offlineCopyDeleted) {
        LaunchedEffect(Unit) { navigator.navigateBack() }
        return
    }
    val work by viewModel.work.collectAsStateWithLifecycle()
    val actions = remember(viewModel, work) { galleryDetailActions(viewModel, work) }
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
    val detail = uiState.detail
    var picking by rememberSaveable(uiState.siteId.value, uiState.mediaId) { mutableStateOf(false) }
    val stageKey = when {
        uiState.isLoading && detail == null -> 0
        uiState.authRequired -> 1
        detail == null -> 2
        else -> 3
    }
    RavenWorkDetailScaffold(
        item = detail?.item ?: uiState.placeholderItem,
        onBack = navigator::navigateBack,
        modifier = modifier.testTag(ReaderTestTags.GALLERY_DETAIL_SCREEN),
        actions = {
            if (stageKey == 3 && detail != null) {
                val serial = !detail.chaptersUrl.isNullOrBlank()
                if (serial || detail.pageCount > 1 || detail.pages.size > 1) {
                    RavenTextButton(
                        text = stringResource(if (serial) R.string.gallery_open_chapters else R.string.gallery_jump_page),
                        modifier = Modifier.testTag("gallery_open_position"),
                        accent = false,
                        onClick = { picking = true },
                    )
                }
                WorkCommentsAction(actions.work)
            }
            if (!uiState.isLocal && !uiState.offlineOnly && detail != null) {
                RavenIconButton(onClick = actions.loadActions.loadDetail, contentDescription = "刷新") {
                    Icon(RavenIcons.Outlined.Refresh, contentDescription = null, tint = LocalRavenColors.current.inkPrimary)
                }
            }
        },
    ) { layout ->
        GalleryDetailStage(
            navigator, parent, uiState, detail, layout, stageKey, showAllPreviewPagesState, actions,
            picking = picking, onPickingChange = { picking = it },
        )
        GalleryExportStatus(uiState, snackbarHostState)
    }
}
