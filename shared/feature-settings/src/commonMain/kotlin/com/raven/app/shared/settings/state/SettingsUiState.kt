package com.raven.app.shared.settings.state

import androidx.compose.runtime.Immutable
import com.raven.app.shared.settings.model.BackupPanelState
import com.raven.app.shared.settings.model.GeneralSettingsState
import com.raven.app.shared.settings.model.LanSyncState
import com.raven.app.shared.settings.model.PrivacySettingsState
import com.raven.app.shared.settings.model.SettingsSection
import com.raven.app.shared.settings.model.StorageSettingsState
import com.raven.app.shared.settings.model.WebDavConfigState

/**
 * Immutable UI state for `:shared:feature-settings`.
 * Never stores plaintext PINs, backup passphrases, or WebDAV secrets.
 */
@Immutable
data class SettingsUiState(
    val selectedSection: SettingsSection = SettingsSection.GENERAL,
    val showingDetailOnCompact: Boolean = false,
    val general: GeneralSettingsState = GeneralSettingsState(),
    val privacy: PrivacySettingsState = PrivacySettingsState(),
    val storage: StorageSettingsState = StorageSettingsState(),
    val backup: BackupPanelState = BackupPanelState(),
    val webDav: WebDavConfigState = WebDavConfigState(),
    val lanSync: LanSyncState = LanSyncState(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)
