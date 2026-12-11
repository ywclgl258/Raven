package com.raven.app.feature.settings

import androidx.compose.runtime.Composable

@Composable
internal fun SettingsMainPinSheet(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    PrivacyPinSetupSheet(
        hasExistingPin = uiState.hasAppPin,
        onSavePin = { newPin, currentPin, bioOk, onResult ->
            actions.security.onConfigureAppPinVerified(newPin, currentPin, bioOk) { saved ->
                if (saved) onOpenSheet(SettingsSheetKind.NONE)
                onResult(saved)
            }
        },
        onClearPin = { currentPin, bioOk, onResult ->
            actions.security.onClearAppPinVerified(currentPin, bioOk) { cleared ->
                if (cleared) onOpenSheet(SettingsSheetKind.NONE)
                onResult(cleared)
            }
        },
        onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
    )
}

@Composable
internal fun SettingsDecoyPinSheet(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    DecoyPinSetupSheet(
        hasDecoyPin = uiState.hasDecoyPin,
        onSaveDecoyPin = { decoyPin, mainPin, bioOk, onResult ->
            actions.security.onConfigureDecoyPin(decoyPin, mainPin, bioOk) { saved ->
                if (saved) onOpenSheet(SettingsSheetKind.NONE)
                onResult(saved)
            }
        },
        onClearDecoyPin = { mainPin, bioOk, onResult ->
            actions.security.onClearDecoyPin(mainPin, bioOk) { cleared ->
                if (cleared) onOpenSheet(SettingsSheetKind.NONE)
                onResult(cleared)
            }
        },
        onDismiss = { onOpenSheet(SettingsSheetKind.NONE) },
    )
}
