package com.raven.app.shared.settings.data

import com.raven.app.shared.bridge.MigrationSummaryModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.FileSystemPort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Default [SettingsGateway] wired directly into [RavenCoreBridge] and [FileSystemPort].
 */
class BridgeSettingsGateway(
    private val bridge: RavenCoreBridge,
    private val fileSystem: FileSystemPort,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SettingsGateway {
    override suspend fun getString(key: String): String? = withContext(ioDispatcher) {
        bridge.settingGetString(key)
    }

    override suspend fun putString(key: String, value: String): Unit = withContext(ioDispatcher) {
        bridge.settingPutString(key, value)
    }

    override suspend fun getBool(key: String): Boolean? = withContext(ioDispatcher) {
        bridge.settingGetBool(key)
    }

    override suspend fun putBool(key: String, value: Boolean): Unit = withContext(ioDispatcher) {
        bridge.settingPutBool(key, value)
    }

    override suspend fun setGlobalIncognito(enabled: Boolean): Unit = withContext(ioDispatcher) {
        bridge.setGlobalIncognito(enabled)
    }

    override suspend fun setSiteIncognito(siteId: String, enabled: Boolean): Unit =
        withContext(ioDispatcher) {
            bridge.setSiteIncognito(siteId, enabled)
        }

    override suspend fun isIncognito(siteId: String): Boolean = withContext(ioDispatcher) {
        bridge.isIncognito(siteId)
    }

    override suspend fun setHiddenSites(siteIds: List<String>): Unit = withContext(ioDispatcher) {
        bridge.setHiddenSites(siteIds)
    }

    override suspend fun setHiddenShelves(shelfIds: List<String>): Unit = withContext(ioDispatcher) {
        bridge.setHiddenShelves(shelfIds)
    }

    override suspend fun hashPinV2(pin: String): String = withContext(ioDispatcher) {
        bridge.hashPinV2(pin)
    }

    override suspend fun verifyPin(pin: String, storedRecordJson: String): Boolean =
        withContext(ioDispatcher) {
            bridge.verifyPin(pin, storedRecordJson)
        }

    override suspend fun vaultSealUtf8(plaintext: String, aad: String): String =
        withContext(ioDispatcher) {
            bridge.vaultSealUtf8(plaintext, aad)
        }

    override suspend fun vaultOpenUtf8(ciphertext: String, aad: String): String =
        withContext(ioDispatcher) {
            bridge.vaultOpenUtf8(ciphertext, aad)
        }

    override suspend fun pickSaveBackupFile(suggestedName: String): String? =
        fileSystem.pickSaveFile(
            title = "导出加密备份（RVNBK02）",
            suggestedName = suggestedName,
            extension = "rvnbk",
        )

    override suspend fun pickOpenBackupFile(): String? =
        fileSystem.pickOpenFile(
            title = "选择备份文件（RVNBK01 / RVNBK02）",
            extensions = listOf("rvnbk", "bin", "bak"),
        )

    override suspend fun exportEncryptedBackupV2(
        path: String,
        payloadJson: String,
        passphrase: String,
    ) {
        val encrypted = withContext(ioDispatcher) {
            bridge.encryptBackupV2(payloadJson, passphrase)
        }
        fileSystem.writeBytes(path, encrypted)
    }

    override suspend fun importEncryptedBackupAny(path: String, passphrase: String): String {
        val blob = fileSystem.readBytes(path)
        return withContext(ioDispatcher) {
            bridge.decryptBackupAny(blob, passphrase)
        }
    }

    override suspend fun migrateStoragePrivateToShared(
        privateRoot: String,
        sharedRoot: String,
    ): MigrationSummaryModel = withContext(ioDispatcher) {
        bridge.migrateStoragePrivateToShared(privateRoot, sharedRoot)
    }
}
