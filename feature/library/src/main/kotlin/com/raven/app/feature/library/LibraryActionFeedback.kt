package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.LocalRavenSnackbarBottomClearance
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

internal data class LibraryFeedbackEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

internal class LibraryActionFeedback(private val scope: CoroutineScope) {
    // A pane that is no longer visible has no reason to show these results on its next visit.
    private val events = MutableSharedFlow<String>()
    val messages = events.asSharedFlow()

    private val richEvents = MutableSharedFlow<LibraryFeedbackEvent>()
    val feedbackEvents = richEvents.asSharedFlow()

    fun show(message: String) {
        if (message.isBlank()) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            richEvents.emit(LibraryFeedbackEvent(message))
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            events.emit(message)
        }
    }

    fun show(message: String, actionLabel: String?, onAction: (() -> Unit)?) {
        if (message.isBlank()) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            richEvents.emit(LibraryFeedbackEvent(message, actionLabel, onAction))
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            events.emit(message)
        }
    }

    fun showFailure(error: Throwable, fallback: String) {
        show(error.message?.takeIf(String::isNotBlank) ?: fallback)
    }
}

@Composable
internal fun BoxScope.LibraryActionFeedbackHost(
    messages: Flow<String>,
    selectionMode: Boolean,
    scrolled: Boolean,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val host = remember(messages, lifecycle) { SnackbarHostState() }
    LaunchedEffect(messages, lifecycle, host) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            messages.collect { message ->
                // Material queues each request. The pane cancels both the active and waiting requests on exit.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    host.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Short)
                }
            }
        }
    }
    LibrarySnackbarHost(hostState = host, selectionMode = selectionMode, scrolled = scrolled)
}

@Composable
internal fun BoxScope.LibraryActionFeedbackEventHost(
    feedbackEvents: Flow<LibraryFeedbackEvent>,
    selectionMode: Boolean,
    scrolled: Boolean,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val host = remember(feedbackEvents, lifecycle) { SnackbarHostState() }
    LaunchedEffect(feedbackEvents, lifecycle, host) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            feedbackEvents.collect { event ->
                launch(start = CoroutineStart.UNDISPATCHED) {
                    val result = host.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        withDismissAction = true,
                        duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        event.onAction?.invoke()
                    }
                }
            }
        }
    }
    LibrarySnackbarHost(hostState = host, selectionMode = selectionMode, scrolled = scrolled)
}

/** Leave the last selectable row above the toolbar, app dock and system navigation. */
@Composable
internal fun librarySelectionBottomPadding(): Dp =
    96.dp + LocalRavenSnackbarBottomClearance.current + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()

@Composable
private fun BoxScope.LibrarySnackbarHost(
    hostState: SnackbarHostState,
    selectionMode: Boolean,
    scrolled: Boolean,
) {
    RavenSnackbarHost(
        hostState = hostState,
        modifier = Modifier.align(Alignment.BottomCenter),
        // Keep both the selection toolbar and the scroll-to-top button reachable.
        bottomClearance = when {
            selectionMode -> 76.dp + LocalRavenSnackbarBottomClearance.current
            scrolled -> 60.dp
            else -> 0.dp
        },
    )
}
