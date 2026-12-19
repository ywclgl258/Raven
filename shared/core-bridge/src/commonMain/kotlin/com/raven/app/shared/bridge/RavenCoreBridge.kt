package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.OsVaultPort
import kotlinx.coroutines.flow.Flow

expect class RavenCoreBridge : AutoCloseable {
    val dbInvalidations: Flow<DbInvalidationEventModel>

    fun healthCheck(): CoreHealthSnapshot
    fun kvPut(key: String, value: String)
    fun kvGet(key: String): String?
    fun listPlugins(): List<PluginSummaryModel>
    fun setSystemProxy(proxyUrl: String?, bypassHosts: List<String> = emptyList())

    // Vault & Crypto
    fun setVaultPort(vaultPort: OsVaultPort)
    fun hasVaultPort(): Boolean
    fun vaultSealUtf8(plaintext: String, aad: String): String
    fun vaultOpenUtf8(ciphertext: String, aad: String): String
    fun encryptBackupV2(payloadJson: String, passphrase: String): ByteArray
    fun decryptBackupAny(blob: ByteArray, passphrase: String): String
    fun hashPinV2(pin: String): String
    fun verifyPin(pin: String, storedRecordJson: String): Boolean

    // Settings, Incognito, Privacy, Favorites, FTS4
    fun settingPutString(key: String, value: String)
    fun settingGetString(key: String): String?
    fun settingPutBool(key: String, value: Boolean)
    fun settingGetBool(key: String): Boolean?
    fun isDatastoreV1Migrated(): Boolean
    fun markDatastoreV1Migrated()
    fun setGlobalIncognito(enabled: Boolean)
    fun setSiteIncognito(siteId: String, enabled: Boolean)
    fun isIncognito(siteId: String): Boolean
    fun setHiddenSites(siteIds: List<String>)
    fun setHiddenShelves(shelfIds: List<String>)
    fun upsertFavorite(record: FavoriteRecordModel)
    fun deleteFavorite(siteId: String, kind: String, targetId: String)
    fun searchLibrary(query: String, limit: Int): List<LibrarySearchHitModel>

    // Media Utils & Storage Migration
    fun validateImageBytes(bytes: ByteArray): ImageValidationModel
    fun unscrambleJmImage(
        bytes: ByteArray,
        chapterId: Long,
        filenameStem: String,
        outputFormat: String = "png",
    ): ByteArray
    fun inspectCbzFile(path: String): CbzInspectModel
    fun migrateStoragePrivateToShared(privateRoot: String, sharedRoot: String): MigrationSummaryModel

    // Async WASM & Local Media Proxy
    suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel
    suspend fun pingPlugin(siteId: String, input: String): String
    suspend fun pluginLoadHome(siteId: String, language: String = "zh"): SiteHomeFeedModel
    suspend fun pluginSearch(
        siteId: String,
        query: String,
        sort: String = "latest",
        page: Int = 1,
        language: String = "zh",
    ): SiteFeedPageModel
    suspend fun pluginLoadVideoDetail(siteId: String, url: String): SiteVideoDetailModel
    suspend fun pluginLoadGalleryDetail(siteId: String, url: String): SiteGalleryDetailModel
    suspend fun pluginLoadGalleryPage(
        siteId: String,
        pageUrl: String,
        preferOriginal: Boolean = false,
    ): SiteGalleryPageInfoModel
    suspend fun startMediaProxy(): ProxyStatusModel
    suspend fun stopMediaProxy()
    suspend fun registerProxyStream(request: ProxyStreamRequest): String
    suspend fun unregisterProxyStream(streamId: String)

    override fun close()

    companion object {
        fun open(dbPath: String): RavenCoreBridge
        fun open(dbPath: String, vaultPort: OsVaultPort): RavenCoreBridge
    }
}
