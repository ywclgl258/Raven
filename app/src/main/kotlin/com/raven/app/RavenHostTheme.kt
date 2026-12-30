package com.raven.app

import android.app.Activity
import android.view.WindowManager
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.network.ravenImageRequestDecorator
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.requiresSecureWindow
import kotlinx.coroutines.flow.MutableSharedFlow

@Composable
internal fun Activity.RavenHostTheme(
    settings: AppSettings,
    safeCoverMode: Boolean,
    darkMediaChrome: Boolean = false,
    content: @Composable () -> Unit,
) {
    RavenTheme(
        reduceTransparency = settings.reduceTransparency,
        uiSoundEffectsEnabled = settings.uiSoundEffectsEnabled,
        safeCoverMode = safeCoverMode,
        themeMode = settings.themeMode,
        dynamicColor = settings.dynamicColorEnabled,
        reduceMotion = settings.reduceMotion,
        hapticFeedbackEnabled = settings.hapticFeedbackEnabled,
    ) {
        val darkIcons = !darkMediaChrome && !LocalRavenDarkTheme.current
        SideEffect { window.applySystemBarAppearance(darkStatusIcons = darkIcons, darkNavigationIcons = darkIcons) }
        CompositionLocalProvider(
            LocalRavenImageRequestDecorator provides ::ravenImageRequestDecorator,
            LocalSafeCoverMode provides safeCoverMode,
        ) { ProvideAccountActions(settings, content) }
    }
}

@Composable
internal fun Activity.SecureHostWindow(
    secureSetting: Boolean?,
    privateUnlocked: Boolean,
    lock: AppLockSessionState,
    trustedSettings: Boolean,
) {
    val secure = remember(secureSetting, privateUnlocked, lock.lockInitialized, lock.isLocked, trustedSettings) {
        requiresSecureWindow(secureSetting, privateUnlocked, lock.lockInitialized, lock.isLocked, trustedSettings)
    }
    SideEffect {
        val protected = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        if (secure && !protected) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!secure && protected) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
internal fun rememberHostSnackbar(notices: MutableSharedFlow<HostNotice>): SnackbarHostState {
    val hostSnackbarState = remember(notices) { SnackbarHostState() }
    LaunchedEffect(notices) {
        hostSnackbarState.collectHostNotices(notices)
    }
    return hostSnackbarState
}
