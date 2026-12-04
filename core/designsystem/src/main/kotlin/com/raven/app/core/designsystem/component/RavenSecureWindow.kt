package com.raven.app.core.designsystem.component

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Computes the resulting window flags when restoring or applying [WindowManager.LayoutParams.FLAG_SECURE].
 * Preserves pre-existing `FLAG_SECURE` inherited from the host window so disposing a secure modal
 * never weakens an already protected activity window.
 */
internal fun resolveRestoredSecureWindowFlags(
    currentFlags: Int,
    originallySecure: Boolean,
    flagMask: Int = WindowManager.LayoutParams.FLAG_SECURE,
): Int = if (originallySecure) {
    currentFlags or flagMask
} else {
    currentFlags and flagMask.inv()
}

/**
 * Applies [WindowManager.LayoutParams.FLAG_SECURE] to the enclosing [androidx.compose.ui.window.DialogWindowProvider]
 * window while [secure] is `true`, and cleanly restores the prior flag state on dispose so reused
 * or subsequent non-secure sheets/dialogs are never contaminated.
 */
@Composable
internal fun RavenSecureWindowEffect(secure: Boolean) {
    if (!secure) return
    val view = LocalView.current
    val dialogWindow = remember(view) { findDialogWindow(view) }
    DisposableEffect(dialogWindow, secure) {
        val window = dialogWindow ?: return@DisposableEffect onDispose {}
        val originallySecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!originallySecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (!originallySecure) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}
