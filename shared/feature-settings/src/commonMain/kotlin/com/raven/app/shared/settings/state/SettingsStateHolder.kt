package com.raven.app.shared.settings.state

import com.raven.app.shared.designsystem.theme.RavenThemeMode
import com.raven.app.shared.settings.data.SettingsGateway
import com.raven.app.shared.settings.model.GeneralSettingsState
import com.raven.app.shared.settings.model.LanSyncPhase
import com.raven.app.shared.settings.model.LanSyncState
import com.raven.app.shared.settings.model.PrivacySettingsState
import com.raven.app.shared.settings.model.SettingsKeys
import com.raven.app.shared.settings.model.SettingsSection
import com.raven.app.shared.settings.model.StorageRootMode
import com.raven.app.shared.settings.model.WebDavConfigState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Unidirectional state holder for `:shared:feature-settings`.
 * Guarantees plaintext PINs, backup passphrases, and WebDAV secrets are never retained in [state].
 */
class SettingsStateHolder(
    private val gateway: SettingsGateway,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        loadSettings()
    }

    fun loadSettings() {
        scope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val theme = gateway.getString(SettingsKeys.THEME_MODE)
                    ?.let { raw -> RavenThemeMode.entries.firstOrNull { it.name == raw } }
                    ?: RavenThemeMode.DARK
                val general = GeneralSettingsState(
                    themeMode = theme,
                    reduceMotion = gateway.getBool(SettingsKeys.REDUCE_MOTION) ?: false,
                    reduceTransparency = gateway.getBool(SettingsKeys.REDUCE_TRANSPARENCY) ?: false,
                    defaultSiteId = gateway.getString(SettingsKeys.DEFAULT_SITE_ID).orEmpty(),
                    autoScrollSpeedDp = gateway.getString(SettingsKeys.AUTO_SCROLL_SPEED_DP)
                        ?.toFloatOrNull() ?: 48f,
                )
                val privacy = PrivacySettingsState(
                    globalIncognito = gateway.getBool(SettingsKeys.GLOBAL_INCOGNITO) ?: false,
                    siteIncognitoIds = decodeSet(gateway.getString(SettingsKeys.SITE_INCOGNITO_IDS)),
                    hiddenSiteIds = decodeSet(gateway.getString(SettingsKeys.HIDDEN_SITE_IDS)),
                    hiddenShelfIds = decodeSet(gateway.getString(SettingsKeys.HIDDEN_SHELF_IDS)),
                    pinConfigured = !gateway.getString(SettingsKeys.PIN_RECORD_JSON).isNullOrBlank(),
                )
                val rootMode = gateway.getString(SettingsKeys.STORAGE_ROOT_MODE)
                    ?.let { raw -> StorageRootMode.entries.firstOrNull { it.name == raw } }
                    ?: StorageRootMode.PRIVATE
                val webDav = WebDavConfigState(
                    endpointUrl = gateway.getString(SettingsKeys.WEBDAV_ENDPOINT_URL).orEmpty(),
                    username = gateway.getString(SettingsKeys.WEBDAV_USERNAME).orEmpty(),
                    hasSavedSecret = !gateway.getString(SettingsKeys.WEBDAV_SECRET_SEALED).isNullOrBlank(),
                )
                _state.update { current ->
                    current.copy(
                        general = general,
                        privacy = privacy,
                        storage = current.storage.copy(activeRoot = rootMode),
                        webDav = webDav,
                        isLoading = false,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _state.update { it.copy(isLoading = false, errorMessage = ex.message ?: "读取设置失败") }
            }
        }
    }

    fun selectSection(section: SettingsSection) {
        _state.update { it.copy(selectedSection = section, showingDetailOnCompact = true) }
    }

    fun navigateBackOnCompact() {
        _state.update { it.copy(showingDetailOnCompact = false) }
    }

    fun setThemeMode(mode: RavenThemeMode) {
        scope.launch {
            runGuarded("保存主题失败") {
                gateway.putString(SettingsKeys.THEME_MODE, mode.name)
                _state.update { it.copy(general = it.general.copy(themeMode = mode)) }
            }
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        scope.launch {
            runGuarded("保存动效设置失败") {
                gateway.putBool(SettingsKeys.REDUCE_MOTION, enabled)
                _state.update { it.copy(general = it.general.copy(reduceMotion = enabled)) }
            }
        }
    }

    fun setReduceTransparency(enabled: Boolean) {
        scope.launch {
            runGuarded("保存透明度设置失败") {
                gateway.putBool(SettingsKeys.REDUCE_TRANSPARENCY, enabled)
                _state.update { it.copy(general = it.general.copy(reduceTransparency = enabled)) }
            }
        }
    }

    fun setDefaultSiteId(siteId: String) {
        val clean = siteId.trim()
        scope.launch {
            runGuarded("保存默认站点失败") {
                gateway.putString(SettingsKeys.DEFAULT_SITE_ID, clean)
                _state.update { it.copy(general = it.general.copy(defaultSiteId = clean)) }
            }
        }
    }

    fun setAutoScrollSpeedDp(speedDp: Float) {
        val clamped = speedDp.coerceIn(12f, 240f)
        scope.launch {
            runGuarded("保存自动滚动速度失败") {
                gateway.putString(SettingsKeys.AUTO_SCROLL_SPEED_DP, clamped.toString())
                _state.update { it.copy(general = it.general.copy(autoScrollSpeedDp = clamped)) }
            }
        }
    }

    fun setGlobalIncognito(enabled: Boolean) {
        scope.launch {
            runGuarded("更新全局无痕模式失败") {
                gateway.setGlobalIncognito(enabled)
                gateway.putBool(SettingsKeys.GLOBAL_INCOGNITO, enabled)
                _state.update {
                    it.copy(
                        privacy = it.privacy.copy(globalIncognito = enabled),
                        statusMessage = if (enabled) "全局无痕模式已开启" else "全局无痕模式已关闭",
                    )
                }
            }
        }
    }

    fun setSiteIncognito(siteId: String, enabled: Boolean) {
        val clean = siteId.trim()
        if (clean.isEmpty()) return
        scope.launch {
            runGuarded("更新站点无痕模式失败") {
                gateway.setSiteIncognito(clean, enabled)
                val next = if (enabled) _state.value.privacy.siteIncognitoIds + clean else _state.value.privacy.siteIncognitoIds - clean
                gateway.putString(SettingsKeys.SITE_INCOGNITO_IDS, encodeSet(next))
                _state.update { it.copy(privacy = it.privacy.copy(siteIncognitoIds = next)) }
            }
        }
    }

    fun toggleHiddenSite(siteId: String, hidden: Boolean) {
        val clean = siteId.trim()
        if (clean.isEmpty()) return
        val next = if (hidden) _state.value.privacy.hiddenSiteIds + clean else _state.value.privacy.hiddenSiteIds - clean
        scope.launch {
            runGuarded("更新隐藏站点失败") {
                gateway.setHiddenSites(next.sorted())
                gateway.putString(SettingsKeys.HIDDEN_SITE_IDS, encodeSet(next))
                _state.update { it.copy(privacy = it.privacy.copy(hiddenSiteIds = next)) }
            }
        }
    }

    fun toggleHiddenShelf(shelfId: String, hidden: Boolean) {
        val clean = shelfId.trim()
        if (clean.isEmpty()) return
        val next = if (hidden) _state.value.privacy.hiddenShelfIds + clean else _state.value.privacy.hiddenShelfIds - clean
        scope.launch {
            runGuarded("更新隐藏书架失败") {
                gateway.setHiddenShelves(next.sorted())
                gateway.putString(SettingsKeys.HIDDEN_SHELF_IDS, encodeSet(next))
                _state.update { it.copy(privacy = it.privacy.copy(hiddenShelfIds = next)) }
            }
        }
    }

    fun configurePin(pin: String) {
        if (pin.length < 4) {
            _state.update { it.copy(privacy = it.privacy.copy(pinLockStatusMessage = "PIN 至少需要 4 位字符")) }
            return
        }
        scope.launch {
            runGuarded("配置 PIN 失败") {
                val recordJson = gateway.hashPinV2(pin)
                gateway.putString(SettingsKeys.PIN_RECORD_JSON, recordJson)
                _state.update {
                    it.copy(
                        privacy = it.privacy.copy(
                            pinConfigured = true,
                            pinLockStatusMessage = "PIN v2 已安全哈希保存（不保留明文）",
                        ),
                    )
                }
            }
        }
    }

    fun verifyPin(pin: String) {
        scope.launch {
            runGuarded("校验 PIN 失败") {
                val stored = gateway.getString(SettingsKeys.PIN_RECORD_JSON)
                val msg = when {
                    stored.isNullOrBlank() -> "尚未配置 PIN"
                    gateway.verifyPin(pin, stored) -> "PIN 校验通过"
                    else -> "PIN 不正确"
                }
                _state.update { it.copy(privacy = it.privacy.copy(pinLockStatusMessage = msg)) }
            }
        }
    }

    fun setStorageRootMode(mode: StorageRootMode) {
        scope.launch {
            runGuarded("保存存储模式失败") {
                gateway.putString(SettingsKeys.STORAGE_ROOT_MODE, mode.name)
                _state.update { it.copy(storage = it.storage.copy(activeRoot = mode)) }
            }
        }
    }

    fun migratePrivateToShared(privateRoot: String, sharedRoot: String) {
        val src = privateRoot.trim()
        val dst = sharedRoot.trim()
        if (src.isEmpty() || dst.isEmpty()) {
            _state.update { it.copy(storage = it.storage.copy(statusMessage = "请填写源目录与目标目录")) }
            return
        }
        scope.launch {
            _state.update { it.copy(storage = it.storage.copy(migrating = true, statusMessage = "正在迁移并执行 SHA-256 校验…")) }
            try {
                val summary = gateway.migrateStoragePrivateToShared(src, dst)
                val nextRoot = if (summary.verifiedSha256) StorageRootMode.SHARED else _state.value.storage.activeRoot
                if (summary.verifiedSha256) {
                    gateway.putString(SettingsKeys.STORAGE_ROOT_MODE, StorageRootMode.SHARED.name)
                }
                _state.update {
                    it.copy(
                        storage = it.storage.copy(
                            activeRoot = nextRoot,
                            lastMigration = summary,
                            migrating = false,
                            statusMessage = if (summary.verifiedSha256) "迁移完成，SHA-256 校验通过" else "迁移结束，SHA-256 校验未通过",
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _state.update {
                    it.copy(
                        storage = it.storage.copy(
                            migrating = false,
                            statusMessage = ex.message ?: "存储迁移失败",
                        ),
                    )
                }
            }
        }
    }

    fun exportBackup(passphrase: String, payloadJson: String, explicitPath: String? = null) {
        if (passphrase.length < 6) {
            _state.update {
                it.copy(backup = it.backup.copy(message = "备份口令至少需要 6 位字符", isError = true))
            }
            return
        }
        scope.launch {
            _state.update { it.copy(backup = it.backup.copy(busy = true, message = null, isError = false)) }
            try {
                val path = explicitPath ?: gateway.pickSaveBackupFile("raven-backup-v2")
                if (path.isNullOrBlank()) {
                    _state.update { it.copy(backup = it.backup.copy(busy = false, message = "已取消导出", isError = false)) }
                    return@launch
                }
                gateway.exportEncryptedBackupV2(path, payloadJson, passphrase)
                _state.update {
                    it.copy(
                        backup = it.backup.copy(
                            lastExportPath = path,
                            busy = false,
                            message = "RVNBK02 加密备份已导出（不保留口令明文）",
                            isError = false,
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _state.update {
                    it.copy(backup = it.backup.copy(busy = false, message = ex.message ?: "导出备份失败", isError = true))
                }
            }
        }
    }

    fun importBackup(passphrase: String, explicitPath: String? = null) {
        if (passphrase.isEmpty()) {
            _state.update {
                it.copy(backup = it.backup.copy(message = "请输入备份口令", isError = true))
            }
            return
        }
        scope.launch {
            _state.update { it.copy(backup = it.backup.copy(busy = true, message = null, isError = false)) }
            try {
                val path = explicitPath ?: gateway.pickOpenBackupFile()
                if (path.isNullOrBlank()) {
                    _state.update { it.copy(backup = it.backup.copy(busy = false, message = "已取消导入", isError = false)) }
                    return@launch
                }
                val json = gateway.importEncryptedBackupAny(path, passphrase)
                val count = countBackupEntries(json)
                _state.update {
                    it.copy(
                        backup = it.backup.copy(
                            lastImportCount = count,
                            busy = false,
                            message = "解密导入成功，共解析 $count 条记录",
                            isError = false,
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _state.update {
                    it.copy(backup = it.backup.copy(busy = false, message = ex.message ?: "导入或解密失败", isError = true))
                }
            }
        }
    }

    fun saveWebDavConfig(endpointUrl: String, username: String, secret: String) {
        val cleanUrl = endpointUrl.trim()
        val cleanUser = username.trim()
        if (cleanUrl.isEmpty()) {
            _state.update { it.copy(webDav = it.webDav.copy(statusMessage = "请填写 WebDAV 地址")) }
            return
        }
        scope.launch {
            runGuarded("保存 WebDAV 配置失败") {
                gateway.putString(SettingsKeys.WEBDAV_ENDPOINT_URL, cleanUrl)
                gateway.putString(SettingsKeys.WEBDAV_USERNAME, cleanUser)
                var hasSecret = _state.value.webDav.hasSavedSecret
                if (secret.isNotEmpty()) {
                    val sealed = gateway.vaultSealUtf8(secret, SettingsKeys.WEBDAV_VAULT_AAD)
                    gateway.putString(SettingsKeys.WEBDAV_SECRET_SEALED, sealed)
                    hasSecret = true
                }
                _state.update {
                    it.copy(
                        webDav = WebDavConfigState(
                            endpointUrl = cleanUrl,
                            username = cleanUser,
                            hasSavedSecret = hasSecret,
                            statusMessage = if (secret.isNotEmpty()) "凭据已使用 Vault（AAD 隔离）加密保存" else "配置已保存",
                        ),
                    )
                }
            }
        }
    }

    fun startLanPairing(peerLabel: String, pairingCode: String) {
        val cleanPeer = peerLabel.trim()
        val cleanCode = pairingCode.trim()
        if (cleanPeer.isEmpty() || cleanCode.length < 4) {
            failLanSync("请填写对端名称和至少 4 位配对码")
            return
        }
        _state.update {
            it.copy(
                lanSync = LanSyncState(
                    phase = LanSyncPhase.PAIRING,
                    peerLabel = cleanPeer,
                    pairingCode = cleanCode,
                    progress = 0f,
                    message = "正在与「$cleanPeer」建立 LAN Sync v2 配对会话",
                ),
            )
        }
    }

    fun beginLanTransfer() {
        val current = _state.value.lanSync
        if (current.phase != LanSyncPhase.PAIRING) {
            failLanSync("当前未处于配对状态，无法开始传输")
            return
        }
        _state.update {
            it.copy(lanSync = current.copy(phase = LanSyncPhase.TRANSFERRING, progress = 0f, message = "正在传输加密增量快照…"))
        }
    }

    fun updateLanProgress(progress: Float) {
        val current = _state.value.lanSync
        if (current.phase != LanSyncPhase.TRANSFERRING) return
        val clamped = progress.coerceIn(0f, 1f)
        _state.update {
            it.copy(lanSync = current.copy(progress = clamped))
        }
    }

    fun completeLanSync(message: String = "局域网同步已完成") {
        _state.update {
            it.copy(lanSync = it.lanSync.copy(phase = LanSyncPhase.COMPLETED, progress = 1f, message = message))
        }
    }

    fun failLanSync(message: String) {
        _state.update {
            it.copy(lanSync = it.lanSync.copy(phase = LanSyncPhase.ERROR, message = message))
        }
    }

    fun resetLanSync() {
        _state.update { it.copy(lanSync = LanSyncState()) }
    }

    fun clearMessages() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private suspend fun runGuarded(fallbackError: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            _state.update { it.copy(errorMessage = ex.message ?: fallbackError) }
        }
    }

    private fun decodeSet(raw: String?): Set<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun encodeSet(values: Set<String>): String = values.sorted().joinToString(",")

    private fun countBackupEntries(payloadJson: String): Int {
        return when (val element = Json.parseToJsonElement(payloadJson)) {
            is JsonObject -> element.size
            is JsonArray -> element.size
            else -> 1
        }
    }
}
