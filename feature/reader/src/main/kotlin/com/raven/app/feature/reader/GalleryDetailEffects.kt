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
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.launch

@Composable
internal fun GalleryDetailEffects(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    snackbarHostState: SnackbarHostState,
    context: Context,
) {
    ChallengeAutoRetry(
        siteId = uiState.siteId,
        challengeRequired = uiState.challengeRequired,
        onRetry = { viewModel.loadDetail(forceRefresh = true) },
    )

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val exportPicker = rememberExportDocumentPicker { prepared, uri, _ ->
        viewModel.completeSafExport(prepared, uri, context.contentResolver)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPicker by rememberUpdatedState(exportPicker)
    LaunchedEffect(viewModel, navigator, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.pendingCommands.collect { commands ->
                val head = commands.firstOrNull() ?: return@collect
                snapshotFlow { !currentPicker.isBusy() }.first { it }
                viewModel.handleCommand(head.id) { event ->
                    readerResult { currentPicker.launch(event.prepared, false) }.onFailure {
                        viewModel.completeSafExport(event.prepared, null, context.contentResolver)
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberGalleryClipboard(snackbarHostState: SnackbarHostState): (String, String) -> Unit {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val clipboardScope = rememberCoroutineScope()
    val copyToClipboard: (String, String) -> Unit = remember(clipboard, clipboardScope, snackbarHostState) {
        { text: String, message: String ->
            if (text.isNotBlank()) {
                clipboard.setText(AnnotatedString(text))
                clipboardScope.launch { snackbarHostState.showSnackbar(message) }
            }
        }
    }
    return copyToClipboard
}
