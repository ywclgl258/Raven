package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenAppLockOverlay
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import kotlinx.coroutines.delay

/** Do not attach sensitive views until the process-wide lock decision permits it. */
@Composable
fun RavenPrivacyGate(
    coordinator: AppLockSessionCoordinator,
    onBiometricClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val state by coordinator.state.collectAsStateWithLifecycle()
    val savedState = rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
        if (!state.lockInitialized) return@Box
        if (!state.isLocked) {
            val safeCover = state.safeCoverMode || state.isDecoySession || LocalSafeCoverMode.current
            CompositionLocalProvider(LocalSafeCoverMode provides safeCover) {
                savedState.SaveableStateProvider(if (state.isDecoySession) "guest" else "unlocked", content)
            }
            return@Box
        }
        RavenPinOverlay(coordinator, state, onBiometricClick)
    }
}

@Composable
private fun RavenPinOverlay(
    coordinator: AppLockSessionCoordinator,
    state: AppLockSessionState,
    onBiometricClick: (() -> Unit)?,
) {
    val deadline = state.lockoutUntilElapsedMs
    var remaining by remember(deadline) { mutableIntStateOf(coordinator.lockoutSecondsRemaining().toInt()) }
    LaunchedEffect(deadline) {
        if (deadline == 0L) return@LaunchedEffect
        while (remaining > 0) {
            delay(1_000L)
            remaining = coordinator.lockoutSecondsRemaining().toInt()
        }
        coordinator.onLockoutExpired()
    }
    RavenAppLockOverlay(
        onSubmitPinAsync = { coordinator.verifyPin(it) },
        errorMessage = state.errorMessage,
        lockoutSecondsRemaining = remaining,
        onBiometricClick = onBiometricClick,
    )
}
