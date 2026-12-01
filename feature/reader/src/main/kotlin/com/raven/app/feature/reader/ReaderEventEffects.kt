package com.raven.app.feature.reader

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.raven.app.core.model.RavenRoute
import kotlinx.coroutines.delay

@Composable
internal fun ReaderEventEffects(
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    parent: RavenRoute.ReaderParent?,
) {
    val context = LocalContext.current
    val exportPicker = rememberExportDocumentPicker { prepared, uri, tree ->
        viewModel.completeSafExport(prepared, uri, tree, context.contentResolver)
    }
    // Export, Share, and Sequential Queue side-effect events
    LaunchedEffect(viewModel, navigator) {
        viewModel.events.collect { event ->
            when (event) {
                is ReaderEvent.ScrollToPage -> Unit // Handled by active mode viewport
                is ReaderEvent.RequestSaveDocument -> exportPicker(event.prepared, false)
                is ReaderEvent.RequestOpenDocumentTree -> exportPicker(event.prepared, true)
                is ReaderEvent.RequestShareExport -> {
                    val authority = navigator.fileProviderAuthority ?: "${context.packageName}.fileprovider"
                    runCatching {
                        val uris = viewModel.prepareShareUris(
                            context = context,
                            authority = authority,
                            prepared = event.prepared,
                        )
                        val mime = event.prepared.files.firstOrNull()?.mimeType ?: "image/*"
                        navigator.shareFiles(
                            uris = uris,
                            mimeType = mime,
                            subject = event.subject,
                        )
                    }.onFailure {
                        runCatching { viewModel.completeSafExport(event.prepared, null, false, context.contentResolver) }
                    }
                }
                is ReaderEvent.OpenNextQueueItem -> {
                    runCatching {
                        navigator.openQueueItem(
                            item = event.nextItem,
                            queueToken = event.replacement.token,
                            offlineOnly = event.replacement.offlineOnly,
                        )
                    }.onFailure {
                        viewModel.rollbackQueueAdvance(event.previous, event.replacement)
                    }
                }
                is ReaderEvent.OpenChapter -> {
                    runCatching {
                        navigator.openReader(
                            siteId = event.nextItem.siteId,
                            mediaId = event.nextItem.id,
                            url = event.nextItem.url,
                            startPage = 1,
                            offlineOnly = false,
                            queueToken = null,
                            parent = event.parent ?: parent,
                        )
                    }.onFailure {
                        viewModel.onChapterNavigationFailed()
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderNotices(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    snackbarHostState: SnackbarHostState,
) {
    // Auto-dismiss the 3-second Auto-Webtoon undo banner once its window expires.
    LaunchedEffect(uiState.autoWebtoonUndoFromMode) {
        if (uiState.autoWebtoonUndoFromMode != null) {
            delay(3_000L)
            viewModel.dismissAutoWebtoonBanner()
        }
    }
    // Snackbar messages
    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }
}
