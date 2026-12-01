package com.raven.app.feature.reader

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    LaunchedEffect(viewModel, navigator) {
        viewModel.events.collect { event ->
            when (event) {
                is GalleryDetailEvent.RequestSaveDocument -> exportPicker(event.prepared, false)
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
