package com.raven.app.feature.settings

import com.raven.app.core.model.SiteId

/**
 * App-lock, cache and diagnostics actions for the settings hub; same-package extensions of
 * [SettingsViewModel] so call sites are unchanged.
 */
internal fun SettingsViewModel.configureAppPin(
        pin: String,
        onResult: (Boolean) -> Unit = {},
        currentPin: String? = null,
        biometricVerified: Boolean = false,
    ): Boolean = pins.configureAppPin(pin, onResult, currentPin, biometricVerified)

internal fun SettingsViewModel.clearAppPin(
        currentPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.clearAppPin(currentPin, biometricVerified, onResult)

internal fun SettingsViewModel.setAppLockEnabled(
        enabled: Boolean,
        currentPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.setAppLockEnabled(enabled, currentPin, biometricVerified, onResult)

internal fun SettingsViewModel.configureDecoyPin(
        decoyPin: String,
        currentMainPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ): Boolean = pins.configureDecoyPin(decoyPin, currentMainPin, biometricVerified, onResult)

internal fun SettingsViewModel.clearDecoyPin(
        currentMainPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.clearDecoyPin(currentMainPin, biometricVerified, onResult)

internal fun SettingsViewModel.setSafeCoverMode(enabled: Boolean) {
        appLockCoordinator?.setSafeCoverMode(enabled)
    }

internal fun SettingsViewModel.clearStreamingCache() = caches.clearStreaming()

internal fun SettingsViewModel.clearSeekCaches() = caches.clearSeek()

internal fun SettingsViewModel.clearStreamingAndSeekCaches() = caches.clearStreamingAndSeek()

internal fun SettingsViewModel.clearImageCache() = caches.clearImages()

internal fun SettingsViewModel.clearAllCaches() = caches.clearAll()

internal fun SettingsViewModel.clearAllReadingCaches() = caches.clearReading()

internal fun SettingsViewModel.prepareDiagnosticsSnapshot(siteId: SiteId? = null) =
        diagnostics.prepareDiagnosticsSnapshot(siteId ?: uiState.value.settings.activeSiteId)

internal fun SettingsViewModel.runLiveNetworkDiagnostics(siteId: SiteId? = null) = diagnostics.runLiveNetworkDiagnostics(
        siteId ?: auxState.value.diagnostics.selectedSiteId ?: uiState.value.settings.activeSiteId,
    )

internal fun SettingsViewModel.resetMirrorLease(siteId: SiteId) = diagnostics.resetMirrorLease(siteId)

internal fun SettingsViewModel.selectDohPreset(preset: com.raven.app.core.network.DohPreset) =
        diagnostics.selectDohPreset(preset)

internal fun SettingsViewModel.runDohProbe(siteId: SiteId) = diagnostics.runDohProbe(siteId)

internal fun SettingsViewModel.runMirrorBenchmark(siteId: SiteId) = diagnostics.runMirrorBenchmark(siteId)

internal fun SettingsViewModel.checkForUpdates(manual: Boolean = true) = updater.checkForUpdates(manual)

internal fun SettingsViewModel.downloadAvailableUpdate() = updater.downloadAvailableUpdate()

internal fun SettingsViewModel.dismissUpdateSheet() = updater.dismissUpdateSheet()
