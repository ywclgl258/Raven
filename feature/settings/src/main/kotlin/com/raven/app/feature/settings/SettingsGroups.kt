package com.raven.app.feature.settings

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.graphics.vector.ImageVector
import com.raven.app.core.designsystem.icon.RavenIcons

internal enum class SettingsSheetKind {
    NONE,
    STARTUP_DEFAULT_SITE,
    QUALITY,
    DIAGNOSTICS,
    LICENSES,
    PIN_SETUP,
    VERIFY_DISABLE_LOCK,
    DECOY_PIN_SETUP,
    SITE_INCOGNITO,
}

internal enum class SettingsGroup(
    @StringRes val label: Int,
    @StringRes val summary: Int,
    val icon: () -> ImageVector,
) {
    GENERAL(R.string.settings_general, R.string.settings_general_hint, { RavenIcons.Outlined.Palette }),
    PRIVACY(R.string.settings_privacy, R.string.settings_privacy_hint, { RavenIcons.Outlined.Shield }),
    SITES(R.string.settings_sites, R.string.settings_sites_hint, { RavenIcons.Outlined.Public }),
    PLAYBACK(R.string.settings_playback, R.string.settings_playback_hint, { RavenIcons.Outlined.PlayCircle }),
    READING(R.string.settings_reading, R.string.settings_reading_hint, { RavenIcons.Outlined.AutoStories }),
    STORAGE(R.string.settings_storage, R.string.settings_storage_hint, { RavenIcons.Outlined.Folder }),
    NOTIFICATIONS(R.string.settings_notifications, R.string.settings_notifications_hint, { RavenIcons.Outlined.Notifications }),
    SYNC(R.string.settings_sync, R.string.settings_sync_hint, { RavenIcons.Outlined.Sync }),
    ABOUT(R.string.settings_about, R.string.settings_about_hint, { RavenIcons.Outlined.Info });

    val tag = "settings_category_${name.lowercase()}"

    @StringRes
    fun title(isDecoy: Boolean) = if (this == SYNC && isDecoy) R.string.settings_lan else label

    @StringRes
    fun hint(isDecoy: Boolean) = if (this == SYNC && isDecoy) R.string.settings_lan_hint else summary
}

internal val settingsDirectory = listOf(
    listOf(SettingsGroup.GENERAL, SettingsGroup.PRIVACY, SettingsGroup.SITES),
    listOf(SettingsGroup.PLAYBACK, SettingsGroup.READING, SettingsGroup.STORAGE),
    listOf(SettingsGroup.NOTIFICATIONS, SettingsGroup.SYNC, SettingsGroup.ABOUT),
)

internal class SettingsListContent(
    val uiState: SettingsUiState,
    val navigator: SettingsNavigator,
    val actions: SettingsPageActions,
    val onOpenSheet: (SettingsSheetKind) -> Unit,
    val accountsExpanded: Boolean,
    val onExpandAccounts: (Boolean) -> Unit,
    val upscale: UpscaleModelRowState,
    val snackbarHost: SnackbarHostState,
)
