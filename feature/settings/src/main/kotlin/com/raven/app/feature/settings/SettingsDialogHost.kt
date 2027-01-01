package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun SettingsDialogHost(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    colors: RavenExtendedColors,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    activeSiteId: SiteId,
    activeSheet: SettingsSheetKind,
) {
    // Sheet dispatch is a state machine; it is split per functional domain so each branch table
    // stays readable.
    when (activeSheet) {
        SettingsSheetKind.NONE -> Unit
        SettingsSheetKind.STARTUP_DEFAULT_SITE,
        SettingsSheetKind.QUALITY,
        SettingsSheetKind.DIAGNOSTICS,
        SettingsSheetKind.LICENSES ->
            SettingsInfoSheetHost(activeSheet, uiState, actions, colors, onOpenSheet, activeSiteId)
        else ->
            SettingsPrivacySheetHost(activeSheet, uiState, actions, onOpenSheet)
    }
}

@Composable
private fun SettingsInfoSheetHost(
    activeSheet: SettingsSheetKind,
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    colors: RavenExtendedColors,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    activeSiteId: SiteId,
) {
    when (activeSheet) {
        SettingsSheetKind.STARTUP_DEFAULT_SITE -> {
            StartupSiteSheet(uiState, actions, colors, onOpenSheet)
        }

        SettingsSheetKind.QUALITY -> {
            QualitySelectionSheet(uiState, actions, colors, onOpenSheet)
        }

        SettingsSheetKind.DIAGNOSTICS -> {
            NetworkDiagnosticsSheet(
                state = uiState.diagnostics,
                sites = uiState.allSites,
                fallbackSiteId = activeSiteId,
                onSelectSite = { siteId -> actions.diagnostics.onOpenDiagnostics(siteId) },
                onRunProbe = { siteId -> actions.diagnostics.onRunLiveDiagnostics(siteId) },
                onResetMirrorLease = actions.diagnostics.onResetMirrorLease,
                onSelectDohPreset = actions.diagnostics.onSelectDohPreset,
                onRunDohProbe = actions.diagnostics.onRunDohProbe,
                onBenchmarkMirrors = actions.diagnostics.onBenchmarkMirrors,
                onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
            )
        }

        SettingsSheetKind.LICENSES -> {
            LicensesAndDisclaimerSheet(
                appInfo = uiState.appInfo,
                onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
            )
        }

        else -> Unit
    }
}

@Composable
private fun SettingsPrivacySheetHost(
    activeSheet: SettingsSheetKind,
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    when (activeSheet) {
        SettingsSheetKind.PIN_SETUP -> {
            SettingsMainPinSheet(uiState, actions, onOpenSheet)
        }

        SettingsSheetKind.VERIFY_DISABLE_LOCK -> {
            VerifyDisableAppLockSheet(
                onConfirmDisable = { currentPin, bioOk, onResult ->
                    actions.security.onDisableAppLockVerified(currentPin, bioOk) { ok ->
                        if (ok) onOpenSheet(SettingsSheetKind.NONE)
                        onResult(ok)
                    }
                },
                onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
            )
        }

        SettingsSheetKind.DECOY_PIN_SETUP -> {
            SettingsDecoyPinSheet(uiState, actions, onOpenSheet)
        }

        SettingsSheetKind.SITE_INCOGNITO -> {
            SiteIncognitoSheet(
                sites = uiState.allSites,
                incognitoSiteIds = uiState.settings.incognitoSiteIds,
                globalIncognitoEnabled = uiState.settings.incognitoMode,
                onToggleSiteIncognito = actions.privacy.onToggleSiteIncognito,
                onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
            )
        }

        else -> Unit
    }
}

@Composable
internal fun SettingsUpdatePrompt(uiState: SettingsUiState, actions: SettingsPageActions) {
    // Update Available Bottom Sheet
    val availableUpdate = uiState.updateState as? UpdateUiState.Available
    if (availableUpdate != null) {
        UpdateAvailableSheet(
            state = availableUpdate,
            onDownload = actions.update.onDownloadUpdate,
            onInstall = actions.update.onInstallUpdate,
            onDismiss = actions.update.onDismissUpdateSheet,
        )
    }
}
