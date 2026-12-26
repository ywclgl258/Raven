package com.raven.app.feature.reader

import android.content.Context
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
    actions: ReaderScreenActions,
    navigator: ReaderNavigator,
    parent: RavenRoute.ReaderParent?,
) {
    val context = LocalContext.current
    val exportPicker = rememberExportDocumentPicker { prepared, uri, tree ->
        actions.exportActions.completeSafExport(context, prepared, uri, tree)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPicker by rememberUpdatedState(exportPicker)
    val currentParent by rememberUpdatedState(parent)
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(actions.streams.pendingCommands, navigator, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            actions.streams.pendingCommands.collect { commands ->
                val head = commands.firstOrNull() ?: return@collect
                snapshotFlow { !currentPicker.isBusy() }.first { it }
                actions.streams.handleCommand(head.id) { event ->
                    when (event) {
                        is ReaderEvent.OpenDirectory -> with(event.item) { navigator.openGallery(siteId, id, url) }
                        is ReaderEvent.OpenNextQueueItem -> currentActions.navigationActions.openQueuedItem(event) {
                            navigator.deliverQueueItem(event.nextItem, event.replacement.token, event.replacement.offlineOnly)
                        }
                        is ReaderEvent.OpenChapter -> readerResult {
                            navigator.openReader(
                                siteId = event.nextItem.siteId,
                                mediaId = event.nextItem.id,
                                url = event.nextItem.url,
                                parent = event.parent ?: currentParent,
                            )
                        }.onFailure { currentActions.navigationActions.onChapterNavigationFailed() }
                        else -> deliverReaderExport(event, navigator, context, currentPicker, currentActions)
                    }
                }
            }
        }
    }
}

private fun deliverReaderExport(
    event: ReaderEvent,
    navigator: ReaderNavigator,
    context: Context,
    picker: ExportDocumentPicker,
    actions: ReaderScreenActions,
) {
    val prepared = event.preparedExport() ?: return
    readerResult {
        when (event) {
            is ReaderEvent.RequestShareExport -> {
                val authority = navigator.fileProviderAuthority ?: "${context.packageName}.fileprovider"
                val uris = actions.exportActions.prepareShareUris(context, authority, prepared)
                val mime = prepared.files.firstOrNull()?.mimeType ?: "image/*"
                navigator.shareFiles(uris, mime, event.subject)
            }
            else -> picker.launch(prepared, event is ReaderEvent.RequestOpenDocumentTree)
        }
    }.onFailure { actions.exportActions.completeSafExport(context, prepared, null, false) }
}

@Composable
internal fun ReaderNotices(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    snackbarHostState: SnackbarHostState,
) {
    // Auto-dismiss the 3-second Auto-Webtoon undo banner once its window expires.
    LaunchedEffect(uiState.autoWebtoonUndoFromMode) {
        if (uiState.autoWebtoonUndoFromMode != null) {
            delay(3_000L)
            actions.panelActions.dismissAutoWebtoonBanner()
        }
    }
    // Snackbar messages
    LaunchedEffect(uiState.snackbarEventId) {
        val eventId = uiState.snackbarEventId
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            actions.panelActions.clearSnackbar(eventId)
        }
    }
}
