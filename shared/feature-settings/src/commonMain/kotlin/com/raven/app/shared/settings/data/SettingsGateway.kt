package com.raven.app.shared.settings.data

import com.raven.app.shared.bridge.MigrationSummaryModel

/**
 * Data boundary for `:shared:feature-settings`, exposing typed settings, incognito & privacy
 * flags, PIN v2 crypto, OS-vault-sealed WebDAV credentials, `RVNBK02` backup I/O, and storage
 * migration with SHA-256 verification.
 */
interface SettingsGateway {
    suspend fun getString(key: String): String?
    suspend fun putString(key: String, value: String)
    suspend fun getBool(key: String): Boolean?
    suspend fun putBool(key: String, value: Boolean)

    suspend fun setGlobalIncognito(enabled: Boolean)
    suspend fun setSiteIncognito(siteId: String, enabled: Boolean)
    suspend fun isIncognito(siteId: String): Boolean

    suspend fun setHiddenSites(siteIds: List<String>)
    suspend fun setHiddenShelves(shelfIds: List<String>)

    suspend fun hashPinV2(pin: String): String
    suspend fun verifyPin(pin: String, storedRecordJson: String): Boolean

    suspend fun vaultSealUtf8(plaintext: String, aad: String): String
    suspend fun vaultOpenUtf8(ciphertext: String, aad: String): String

    suspend fun pickSaveBackupFile(suggestedName: String): String?
    suspend fun pickOpenBackupFile(): String?
    suspend fun exportEncryptedBackupV2(path: String, payloadJson: String, passphrase: String)
    suspend fun importEncryptedBackupAny(path: String, passphrase: String): String

    suspend fun migrateStoragePrivateToShared(privateRoot: String, sharedRoot: String): MigrationSummaryModel
}
