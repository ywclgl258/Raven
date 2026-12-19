package com.raven.app

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/**
 * Host-level feedback notice replacing Android's light system `Toast` capsules so status
 * messages stay visually aligned with HarmonyOS Dark and never leak disguised launcher icons.
 */
internal data class HostNotice(
    val message: String,
    val actionLabel: String? = null,
    val duration: SnackbarDuration = SnackbarDuration.Short,
    val onAction: (() -> Unit)? = null,
)

internal suspend fun SnackbarHostState.collectHostNotices(notices: SharedFlow<HostNotice>): Unit = coroutineScope {
    var presentation: Job? = null
    notices.collect { (message, actionLabel, duration, onAction) ->
        currentSnackbarData?.dismiss()
        // Let a click that already completed the previous snackbar deliver its action.
        presentation?.join()
        presentation = this@coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = duration,
            )
            if (result == SnackbarResult.ActionPerformed) {
                onAction?.invoke()
            }
        }
    }
}
