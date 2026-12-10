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
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    actions: GalleryDetailActions,
    snackbarHostState: SnackbarHostState,
    context: Context,
) {
    ChallengeAutoOpen(
        siteId = uiState.siteId,
        challengeRequired = uiState.challengeRequired,
        onOpen = { navigator.openSiteChallenge(it, uiState.url) },
    )

    ChallengeAutoRetry(
        siteId = uiState.siteId,
        challengeRequired = uiState.challengeRequired,
        onRetry = actions.loadDetail,
    )

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            actions.clearSnackbar()
        }
    }

    val currentActions by rememberUpdatedState(actions)
    val exportPicker = rememberExportDocumentPicker { prepared, uri, _ ->
        currentActions.completeSafExport(prepared, uri, context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPicker by rememberUpdatedState(exportPicker)
    LaunchedEffect(actions.pendingCommands, navigator, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            actions.pendingCommands.collect { commands ->
                val head = commands.firstOrNull() ?: return@collect
                snapshotFlow { !currentPicker.isBusy() }.first { it }
                actions.handleCommand(head.id) { event ->
                    readerResult { currentPicker.launch(event.prepared, false) }.onFailure {
                        currentActions.completeSafExport(event.prepared, null, context)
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
