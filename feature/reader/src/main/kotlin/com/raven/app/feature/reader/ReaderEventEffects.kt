package com.raven.app.feature.reader

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.platform.LocalContext
import com.raven.app.core.model.RavenRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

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
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPicker by rememberUpdatedState(exportPicker)
    val currentParent by rememberUpdatedState(parent)
    LaunchedEffect(viewModel, navigator, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.pendingCommands.collect { commands ->
                val head = commands.firstOrNull() ?: return@collect
                snapshotFlow { !currentPicker.isBusy() }.first { it }
                viewModel.handleCommand(head.id) { event ->
                    when (event) {
                        is ReaderEvent.OpenNextQueueItem -> viewModel.openQueuedItem(event) {
                            navigator.deliverQueueItem(event.nextItem, event.replacement.token, event.replacement.offlineOnly)
                        }
                        is ReaderEvent.OpenChapter -> readerResult {
                            navigator.openReader(
                                siteId = event.nextItem.siteId,
                                mediaId = event.nextItem.id,
                                url = event.nextItem.url,
                                parent = event.parent ?: currentParent,
                            )
                        }.onFailure { viewModel.onChapterNavigationFailed() }
                        else -> deliverReaderExport(event, viewModel, navigator, context, currentPicker)
                    }
                }
            }
        }
    }
}

private fun deliverReaderExport(
    event: ReaderEvent,
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    context: android.content.Context,
    picker: ExportDocumentPicker,
) {
    val prepared = event.preparedExport() ?: return
    readerResult {
        when (event) {
            is ReaderEvent.RequestShareExport -> {
                val authority = navigator.fileProviderAuthority ?: "${context.packageName}.fileprovider"
                val uris = viewModel.prepareShareUris(context, authority, prepared)
                val mime = prepared.files.firstOrNull()?.mimeType ?: "image/*"
                navigator.shareFiles(uris, mime, event.subject)
            }
            else -> picker.launch(prepared, event is ReaderEvent.RequestOpenDocumentTree)
        }
    }.onFailure { viewModel.completeSafExport(prepared, null, false, context.contentResolver) }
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
