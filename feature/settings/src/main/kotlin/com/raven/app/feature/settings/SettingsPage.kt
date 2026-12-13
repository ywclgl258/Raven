package com.raven.app.feature.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

@Composable
internal fun SettingsPage(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    route: RavenRoute.Settings,
    modifier: Modifier,
    actions: SettingsPageActions,
    upscale: UpscaleModelRowState,
) {
    val colors = LocalRavenColors.current
    val showAccounts = route.section == "accounts"
    val showPrivacy = route.section == "privacy"
    val requestedDiagnostics = route.diagnosticsSiteId?.takeIf(String::isNotBlank)?.let(SiteId::of)
    var selectedGroup by rememberSaveable(
        route.section, route.diagnosticsSiteId,
        saver = nullableEnumStateSaver(SettingsGroup.entries),
    ) {
        mutableStateOf(when {
            showPrivacy -> SettingsGroup.PRIVACY
            showAccounts || requestedDiagnostics != null -> SettingsGroup.SITES
            else -> null
        })
    }
    var activeSheet by rememberSaveable(route, saver = enumStateSaver(SettingsSheetKind.entries)) {
        mutableStateOf(if (requestedDiagnostics == null) SettingsSheetKind.NONE else SettingsSheetKind.DIAGNOSTICS)
    }
    var accountsExpanded by rememberSaveable(route.section) { mutableStateOf(showAccounts) }

    val content = SettingsListContent(
        uiState, navigator, actions,
        onOpenSheet = { activeSheet = it },
        accountsExpanded = accountsExpanded,
        onExpandAccounts = { accountsExpanded = it },
        upscale = upscale,
        snackbarHost = remember { SnackbarHostState() },
    )
    SettingsPageLayout(content, modifier, selectedGroup) { group ->
        if (group == null && requestedDiagnostics != null) navigator.navigateBack()
        else selectedGroup = group
    }
    val diagnosticsSite = requestedDiagnostics ?: uiState.activeSite?.id ?: uiState.settings.activeSiteId
    SettingsDialogHost(uiState, actions, colors, content.onOpenSheet, diagnosticsSite, activeSheet)
    SettingsUpdatePrompt(uiState, actions)
}
