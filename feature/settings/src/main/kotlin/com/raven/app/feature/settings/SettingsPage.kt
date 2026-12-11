package com.raven.app.feature.settings

import android.provider.Settings
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.state.enumStateSaver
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
    val compactListState = rememberLazyListState()
    val showAccounts = route.section == "accounts"
    val showPrivacy = route.section == "privacy"
    val requestedDiagnostics = route.diagnosticsSiteId?.takeIf(String::isNotBlank)?.let(SiteId::of)
    var selectedGroup by rememberSaveable(
        route.section, route.diagnosticsSiteId,
        saver = enumStateSaver(SettingsGroup.entries, SettingsGroup::key),
    ) {
        mutableStateOf(when {
            showPrivacy -> SettingsGroup.PRIVACY
            showAccounts || requestedDiagnostics != null -> SettingsGroup.SITES
            else -> SettingsGroup.GENERAL
        })
    }
    var activeSheet by rememberSaveable(saver = enumStateSaver(SettingsSheetKind.entries)) {
        mutableStateOf(SettingsSheetKind.NONE)
    }
    var accountsExpanded by rememberSaveable(route.section) { mutableStateOf(showAccounts) }
    LaunchedEffect(route) {
        // Items 0 & 1 in compact single-pane mode are RavenLargeTitleHeader and the search bar.
        if (showAccounts) compactListState.scrollToItem(SettingsGroup.SITES.ordinal + 2)
        if (showPrivacy) compactListState.scrollToItem(SettingsGroup.PRIVACY.ordinal + 2)
        if (requestedDiagnostics != null) {
            actions.diagnostics.onOpenDiagnostics(requestedDiagnostics)
            activeSheet = SettingsSheetKind.DIAGNOSTICS
        }
    }

    val content = SettingsListContent(
        uiState, navigator, actions,
        onOpenSheet = { activeSheet = it },
        accountsExpanded = accountsExpanded,
        onExpandAccounts = { accountsExpanded = it },
        upscale = upscale,
    )
    SettingsPageLayout(content, modifier, selectedGroup, { selectedGroup = it }, compactListState)
    val activeSiteId = uiState.activeSite?.id ?: uiState.settings.activeSiteId
    SettingsDialogHost(uiState, actions, colors, content.onOpenSheet, activeSiteId, activeSheet)
    SettingsUpdatePrompt(uiState, actions)
}
