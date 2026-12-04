package com.raven.app.feature.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Applies [WindowManager.LayoutParams.FLAG_SECURE] if not already set on [window] and returns a
 * cleanup action that clears the flag only when this call added it.
 */
internal fun applySecureFlagSafely(
    currentFlags: Int,
    addFlag: (Int) -> Unit,
    clearFlag: (Int) -> Unit,
    secureFlagBit: Int = WindowManager.LayoutParams.FLAG_SECURE,
): () -> Unit {
    val hadFlag = (currentFlags and secureFlagBit) != 0
    if (!hadFlag) addFlag(secureFlagBit)
    return {
        if (!hadFlag) clearFlag(secureFlagBit)
    }
}

internal fun applySecureFlagSafely(window: Window?): () -> Unit {
    if (window == null) return {}
    return applySecureFlagSafely(
        currentFlags = window.attributes.flags,
        addFlag = window::addFlags,
        clearFlag = window::clearFlags,
    )
}

/**
 * Temporarily applies [WindowManager.LayoutParams.FLAG_SECURE] while sensitive credential or
 * backup-password input surfaces are on screen, restoring the prior window flag state on exit.
 */
@Composable
internal fun SecureWindowEffect(enabled: Boolean = true) {
    val context = LocalContext.current
    DisposableEffect(context, enabled) {
        if (!enabled) {
            onDispose { }
        } else {
            val restore = applySecureFlagSafely(context.findActivity()?.window)
            onDispose { restore() }
        }
    }
}

/**
 * Temporarily applies [WindowManager.LayoutParams.FLAG_SECURE] to the enclosing Compose Dialog /
 * BottomSheet window (via [DialogWindowProvider]) and restores it safely on exit.
 */
@Composable
internal fun SecureDialogWindowEffect(enabled: Boolean = true) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (!enabled) {
            onDispose { }
        } else {
            val dialogWindow = (view.parent as? DialogWindowProvider)?.window
            val restore = applySecureFlagSafely(dialogWindow)
            onDispose { restore() }
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
