package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.OsVaultPort
import kotlinx.coroutines.flow.Flow
import uniffi.raven_core.RavenCoreEngine

actual class RavenCoreBridge private constructor(
    private val delegate: UniffiBridgeDelegate,
) : AutoCloseable {
    actual val dbInvalidations: Flow<DbInvalidationEventModel> get() = delegate.dbInvalidations

    actual fun healthCheck(): CoreHealthSnapshot = delegate.healthCheck()
    actual fun kvPut(key: String, value: String) = delegate.kvPut(key, value)
    actual fun kvGet(key: String): String? = delegate.kvGet(key)
    actual fun listPlugins(): List<PluginSummaryModel> = delegate.listPlugins()
    actual fun setSystemProxy(proxyUrl: String?, bypassHosts: List<String>) =
        delegate.setSystemProxy(proxyUrl, bypassHosts)

    actual fun setVaultPort(vaultPort: OsVaultPort) = delegate.setVaultPort(vaultPort)
    actual fun hasVaultPort(): Boolean = delegate.hasVaultPort()
    actual fun vaultSealUtf8(plaintext: String, aad: String): String = delegate.vaultSealUtf8(plaintext, aad)
    actual fun vaultOpenUtf8(ciphertext: String, aad: String): String = delegate.vaultOpenUtf8(ciphertext, aad)
    actual fun encryptBackupV2(payloadJson: String, passphrase: String): ByteArray =
        delegate.encryptBackupV2(payloadJson, passphrase)
    actual fun decryptBackupAny(blob: ByteArray, passphrase: String): String =
        delegate.decryptBackupAny(blob, passphrase)
    actual fun hashPinV2(pin: String): String = delegate.hashPinV2(pin)
    actual fun verifyPin(pin: String, storedRecordJson: String): Boolean =
        delegate.verifyPin(pin, storedRecordJson)

    actual fun settingPutString(key: String, value: String) = delegate.settingPutString(key, value)
    actual fun settingGetString(key: String): String? = delegate.settingGetString(key)
    actual fun settingPutBool(key: String, value: Boolean) = delegate.settingPutBool(key, value)
    actual fun settingGetBool(key: String): Boolean? = delegate.settingGetBool(key)
    actual fun isDatastoreV1Migrated(): Boolean = delegate.isDatastoreV1Migrated()
    actual fun markDatastoreV1Migrated() = delegate.markDatastoreV1Migrated()
    actual fun setGlobalIncognito(enabled: Boolean) = delegate.setGlobalIncognito(enabled)
    actual fun setSiteIncognito(siteId: String, enabled: Boolean) = delegate.setSiteIncognito(siteId, enabled)
    actual fun isIncognito(siteId: String): Boolean = delegate.isIncognito(siteId)
    actual fun setHiddenSites(siteIds: List<String>) = delegate.setHiddenSites(siteIds)
    actual fun setHiddenShelves(shelfIds: List<String>) = delegate.setHiddenShelves(shelfIds)
    actual fun upsertFavorite(record: FavoriteRecordModel) = delegate.upsertFavorite(record)
    actual fun deleteFavorite(siteId: String, kind: String, targetId: String) =
        delegate.deleteFavorite(siteId, kind, targetId)
    actual fun searchLibrary(query: String, limit: Int): List<LibrarySearchHitModel> =
        delegate.searchLibrary(query, limit)

    actual fun validateImageBytes(bytes: ByteArray): ImageValidationModel =
        delegate.validateImageBytes(bytes)
    actual fun unscrambleJmImage(
        bytes: ByteArray,
        chapterId: Long,
        filenameStem: String,
        outputFormat: String,
    ): ByteArray = delegate.unscrambleJmImage(bytes, chapterId, filenameStem, outputFormat)
    actual fun inspectCbzFile(path: String): CbzInspectModel = delegate.inspectCbzFile(path)
    actual fun migrateStoragePrivateToShared(privateRoot: String, sharedRoot: String): MigrationSummaryModel =
        delegate.migrateStoragePrivateToShared(privateRoot, sharedRoot)

    actual suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel =
        delegate.loadWasmPlugin(wasmBytes)
    actual suspend fun pingPlugin(siteId: String, input: String): String =
        delegate.pingPlugin(siteId, input)
    actual suspend fun pluginLoadHome(siteId: String, language: String): SiteHomeFeedModel =
        delegate.pluginLoadHome(siteId, language)
    actual suspend fun pluginSearch(
        siteId: String,
        query: String,
        sort: String,
        page: Int,
        language: String,
    ): SiteFeedPageModel = delegate.pluginSearch(siteId, query, sort, page, language)
    actual suspend fun pluginLoadVideoDetail(siteId: String, url: String): SiteVideoDetailModel =
        delegate.pluginLoadVideoDetail(siteId, url)
    actual suspend fun pluginLoadGalleryDetail(siteId: String, url: String): SiteGalleryDetailModel =
        delegate.pluginLoadGalleryDetail(siteId, url)
    actual suspend fun pluginLoadGalleryPage(
        siteId: String,
        pageUrl: String,
        preferOriginal: Boolean,
    ): SiteGalleryPageInfoModel = delegate.pluginLoadGalleryPage(siteId, pageUrl, preferOriginal)
    actual suspend fun startMediaProxy(): ProxyStatusModel = delegate.startMediaProxy()
    actual suspend fun stopMediaProxy() = delegate.stopMediaProxy()
    actual suspend fun registerProxyStream(request: ProxyStreamRequest): String =
        delegate.registerProxyStream(request)
    actual suspend fun unregisterProxyStream(streamId: String) = delegate.unregisterProxyStream(streamId)

    actual override fun close() = delegate.close()

    actual companion object {
        actual fun open(dbPath: String): RavenCoreBridge =
            RavenCoreBridge(UniffiBridgeDelegate(RavenCoreEngine.open(dbPath)))

        actual fun open(dbPath: String, vaultPort: OsVaultPort): RavenCoreBridge =
            RavenCoreBridge(
                UniffiBridgeDelegate(
                    RavenCoreEngine.openWithVault(dbPath, FfiVaultPortAdapter(vaultPort)),
                ),
            )
    }
}
