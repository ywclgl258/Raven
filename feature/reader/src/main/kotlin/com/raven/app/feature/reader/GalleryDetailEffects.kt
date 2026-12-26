package com.raven.app.feature.reader

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.raven.app.core.model.SERIAL_RESUME_CHAPTER_PICK_NOTICE
import com.raven.app.core.sitespi.GalleryUnlockCache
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
        target = uiState.url,
        challengeRequired = uiState.challengeRequired,
        onRetry = actions.loadActions.loadDetail,
    )

    // A visible per-page unlock may have just finished while this screen was paused; reload once
    // the plugin can consume it so the user lands on the images instead of the error card.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (GalleryUnlockCache.peek(uiState.siteId, uiState.mediaId) != null) actions.loadActions.loadDetail()
    }

    // A page saved against the bare work id cannot name its chapter: say so instead of opening
    // whichever chapter the catalogue happens to list first.
    LaunchedEffect(uiState.resumeNeedsChapterPick, uiState.mediaId) {
        if (uiState.resumeNeedsChapterPick) {
            snackbarHostState.showSnackbar(SERIAL_RESUME_CHAPTER_PICK_NOTICE)
        }
    }

    LaunchedEffect(uiState.snackbarEventId) {
        val eventId = uiState.snackbarEventId
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            actions.loadActions.clearSnackbar(eventId)
        }
    }

    val currentActions by rememberUpdatedState(actions)
    val exportPicker = rememberExportDocumentPicker { prepared, uri, _ ->
        currentActions.loadActions.completeSafExport(prepared, uri, context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPicker by rememberUpdatedState(exportPicker)
    LaunchedEffect(actions.loadActions.pendingCommands, navigator, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            actions.loadActions.pendingCommands.collect { commands ->
                val head = commands.firstOrNull() ?: return@collect
                snapshotFlow { !currentPicker.isBusy() }.first { it }
                actions.loadActions.handleCommand(head.id) { event ->
                    readerResult { currentPicker.launch(event.prepared, false) }.onFailure {
                        currentActions.loadActions.completeSafExport(event.prepared, null, context)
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
