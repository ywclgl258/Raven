package com.raven.app

import android.app.Activity
import android.view.WindowManager
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.network.ravenImageRequestDecorator
import kotlinx.coroutines.flow.MutableSharedFlow

@Composable
internal fun RavenHostTheme(settings: AppSettings, safeCoverMode: Boolean, content: @Composable () -> Unit) {
    RavenTheme(
        reduceTransparency = settings.reduceTransparency,
        uiSoundEffectsEnabled = settings.uiSoundEffectsEnabled,
        safeCoverMode = safeCoverMode,
    ) {
        CompositionLocalProvider(
            LocalRavenImageRequestDecorator provides ::ravenImageRequestDecorator,
            LocalSafeCoverMode provides safeCoverMode,
            content = content,
        )
    }
}

@Composable
internal fun Activity.SecureHostWindow(secureSetting: Boolean?, privateUnlocked: Boolean) {
    LaunchedEffect(secureSetting, privateUnlocked) {
        if (secureSetting != false || privateUnlocked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
internal fun rememberHostSnackbar(notices: MutableSharedFlow<HostNotice>): SnackbarHostState {
    val hostSnackbarState = remember { SnackbarHostState() }
    LaunchedEffect(notices) {
        notices.collect { notice ->
            hostSnackbarState.currentSnackbarData?.dismiss()
            val result = hostSnackbarState.showSnackbar(
                message = notice.message,
                actionLabel = notice.actionLabel,
                duration = notice.duration,
            )
            if (result == SnackbarResult.ActionPerformed) {
                notice.onAction?.invoke()
            }
        }
    }
    return hostSnackbarState
}
