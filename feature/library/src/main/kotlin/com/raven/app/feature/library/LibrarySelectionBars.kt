package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenConfirmDialog

/**
 * HarmonyOS confirmation dialog for destructive or critical library actions
 * (delete download/shelf, clear history/favorites). Disables scrim dismissal when [destructive] is true.
 */
@Composable
internal fun LibraryConfirmBottomSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
) {
    RavenConfirmDialog(
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onConfirm = {
            onDismiss()
            onConfirm()
        },
        destructive = destructive,
    )
}
