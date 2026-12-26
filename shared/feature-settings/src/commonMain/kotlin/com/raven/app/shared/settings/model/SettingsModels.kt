package com.raven.app.shared.settings.model

import androidx.compose.runtime.Immutable
import com.raven.app.shared.bridge.MigrationSummaryModel
import com.raven.app.shared.designsystem.theme.RavenThemeMode

/** Top-level sections exposed in the Raven v2 Settings workspace. */
enum class SettingsSection(val label: String, val subtitle: String) {
    GENERAL("通用", "主题、动效与默认站点"),
    PRIVACY_SECURITY("隐私与安全", "无痕模式、隐藏项与 PIN v2 锁"),
    STORAGE("存储与迁移", "目录模式与 SHA-256 校验迁移"),
    BACKUP_RESTORE("备份与恢复", "RVNBK02 加密备份导出与导入"),
    WEBDAV("WebDAV 同步", "Vault 加密凭据与远端端点"),
    LAN_SYNC("局域网同步", "LAN Sync v2 配对与传输状态机"),
    ABOUT("关于", "版本信息与字体许可声明"),
}

/** Well-known typed setting keys persisted via Rust SQLite settings API. */
object SettingsKeys {
    const val THEME_MODE: String = "ui.theme_mode"
    const val REDUCE_MOTION: String = "ui.reduce_motion"
    const val REDUCE_TRANSPARENCY: String = "ui.reduce_transparency"
    const val DEFAULT_SITE_ID: String = "browse.default_site_id"
    const val AUTO_SCROLL_SPEED_DP: String = "reader.auto_scroll_speed_dp"
    const val GLOBAL_INCOGNITO: String = "privacy.global_incognito"
    const val SITE_INCOGNITO_IDS: String = "privacy.site_incognito_ids"
    const val HIDDEN_SITE_IDS: String = "privacy.hidden_site_ids"
    const val HIDDEN_SHELF_IDS: String = "privacy.hidden_shelf_ids"
    const val PIN_RECORD_JSON: String = "security.pin_record_v2"
    const val STORAGE_ROOT_MODE: String = "storage.root_mode"
    const val WEBDAV_ENDPOINT_URL: String = "webdav.endpoint_url"
    const val WEBDAV_USERNAME: String = "webdav.username"
    const val WEBDAV_SECRET_SEALED: String = "webdav.secret_sealed"
    const val WEBDAV_VAULT_AAD: String = "raven_webdav_vault_v1"
}

/** Appearance and browsing defaults persisted via typed settings. */
@Immutable
data class GeneralSettingsState(
    val themeMode: RavenThemeMode = RavenThemeMode.DARK,
    val reduceMotion: Boolean = false,
    val reduceTransparency: Boolean = false,
    val defaultSiteId: String = "",
    val autoScrollSpeedDp: Float = 48f,
)

/** Privacy, incognito, hidden collections, and PIN v2 configuration (never holds plaintext PIN). */
@Immutable
data class PrivacySettingsState(
    val globalIncognito: Boolean = false,
    val siteIncognitoIds: Set<String> = emptySet(),
    val hiddenSiteIds: Set<String> = emptySet(),
    val hiddenShelfIds: Set<String> = emptySet(),
    val pinConfigured: Boolean = false,
    val pinLockStatusMessage: String? = null,
)

/** Storage root location policy for offline caches and media downloads. */
enum class StorageRootMode(val label: String) {
    PRIVATE("应用私有目录"),
    SHARED("共享存储目录"),
}

/** Storage location & migration state backed by `migrateStoragePrivateToShared`. */
@Immutable
data class StorageSettingsState(
    val activeRoot: StorageRootMode = StorageRootMode.PRIVATE,
    val lastMigration: MigrationSummaryModel? = null,
    val migrating: Boolean = false,
    val statusMessage: String? = null,
)

/** Encrypted backup (`RVNBK02`) panel state — strictly excludes plaintext passphrases. */
@Immutable
data class BackupPanelState(
    val lastExportPath: String? = null,
    val lastImportCount: Int? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)

/** WebDAV configuration summary — password is sealed in OS Vault and never held in state. */
@Immutable
data class WebDavConfigState(
    val endpointUrl: String = "",
    val username: String = "",
    val hasSavedSecret: Boolean = false,
    val statusMessage: String? = null,
)

/** Finite state machine phases for LAN Sync v2 device pairing and transfer. */
enum class LanSyncPhase(val label: String) {
    IDLE("空闲"),
    PAIRING("配对中"),
    TRANSFERRING("传输中"),
    COMPLETED("已完成"),
    ERROR("错误"),
}

/** Live state for the LAN Sync v2 pairing and transfer workflow. */
@Immutable
data class LanSyncState(
    val phase: LanSyncPhase = LanSyncPhase.IDLE,
    val peerLabel: String = "",
    val pairingCode: String = "",
    val progress: Float = 0f,
    val message: String? = null,
)
