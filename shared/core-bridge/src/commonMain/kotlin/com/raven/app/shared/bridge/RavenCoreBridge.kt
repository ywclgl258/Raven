package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.OsVaultPort
import kotlinx.coroutines.flow.Flow

expect class RavenCoreBridge : AutoCloseable {
    val dbInvalidations: Flow<DbInvalidationEventModel>

    fun healthCheck(): CoreHealthSnapshot
    fun kvPut(key: String, value: String)
    fun kvGet(key: String): String?
    fun listPlugins(): List<PluginSummaryModel>
    fun browseNavigation(catalog: List<PluginSummaryModel>?, current: String? = null): BrowseNavigationModel
    fun beginCrossSearch(query: String, catalog: List<PluginSummaryModel>?, kind: String? = null): CrossSearchSession
    fun backgroundInbox(): BackgroundInboxModel
    fun backgroundSearchEnabled(): Boolean
    fun setBackgroundSearch(enabled: Boolean)
    fun openOfflineWork(siteId: String, mediaId: String, kind: String?): OpenedWorkModel
    fun searchInbox(): InboxSnapshotModel
    fun openInboxItem(id: String): OpenedWorkModel
    suspend fun refreshSearch(id: String, background: Boolean = false): Int
    fun forgetSearch(id: String)
    fun activeVideoVisible(siteId: String, mediaId: String): Boolean
    fun activeAudioVisible(siteId: String, mediaId: String): Boolean

    fun siteAuth(siteId: String): SiteAuthMode
    fun browserLogin(siteId: String): AuthBrowserRequest?
    fun rememberBrowseSite(siteId: String)
    fun directoryScopes(siteId: String): List<DirectoryScopeModel>
    suspend fun directoryPage(siteId: String, key: String, page: Int): DirectoryPageModel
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
    fun privacySettings(): PrivacySettingsModel
    fun setSiteHidden(siteId: String, hidden: Boolean)
    fun setShelfHidden(shelfId: String, hidden: Boolean)
    fun librarySnapshot(): LibrarySnapshotModel
    fun createLibraryShelf(name: String): LibraryShelfModel
    fun deleteLibraryShelf(id: String): Boolean
    fun setShelfFavorite(id: String, item: ShelfItemKey, add: Boolean)
    fun saveSmartShelf(rule: SmartShelfModel)
    fun deleteSmartShelf(id: String)
    fun saveSubscriptionTotal(item: LibrarySubscriptionModel)
    fun markSubscriptionRead(item: LibrarySubscriptionModel)
    fun markAllSubscriptionsRead()

    fun importLocalBook(location: String): FavoriteRecordModel
    suspend fun openReader(work: OpenedWorkModel, chapterId: String? = null): ReaderContentModel
    fun openFavorite(siteId: String, kind: String, targetId: String): OpenedWorkModel
    fun configureAudioDownloads(directory: String)
    fun pendingAudioDownloads(): List<AudioDownloadJob>
    fun openSmartRecord(shelfId: String, key: ShelfItemKey): OpenedWorkModel
    fun previewSharedText(text: String): SharedLinkPreview
    fun openSharedText(text: String): OpenedWorkModel
    fun openLatestWork(readingOnly: Boolean): OpenedWorkModel
    fun toggleGlobalIncognito(): Boolean
    fun openBrowseCard(siteId: String, mediaId: String, title: String, kind: String, url: String): OpenedWorkModel
    suspend fun resolvePlayback(work: OpenedWorkModel): PlaybackModel
    fun openDownload(id: String): OpenedWorkModel
    fun listLibraryDownloads(): List<LibraryDownloadModel>
    fun saveLibraryDownload(item: LibraryDownloadModel)
    fun changeDownloadStatus(id: String, newStatus: String, fraction: Float?)
    fun pinLibraryDownload(id: String, pinned: Boolean)
    fun cleanupCompletedDownloads(): Int

    fun listFavorites(): List<FavoriteRecordModel>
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
    internal suspend fun loadWasmPlugin(
        wasmBytes: ByteArray,
        expectedId: String,
        expectedKind: String,
    ): PluginSummaryModel
    suspend fun pingPlugin(siteId: String, input: String): String
    suspend fun browsePage(request: BrowseRequestModel): BrowsePageModel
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
        /**
         * Blocks default library, preference and recovery opens until closed. Call on an IO
         * thread after closing both default stores. Use the returned lease with use { ... }.
         */
        fun beginV20Cutover(sourcePath: String, destinationPath: String): AutoCloseable

        /**
         * Inspect changes since the copy on an IO thread after closing both engines.
         * Use the result with use { ... } to release exclusive access to both stores.
         */
        fun inspectV20Rollback(sourcePath: String, destinationPath: String): RollbackInspection

        /** Blocking snapshot of the v20 library and sibling preference database into a new v21 file. */
        fun prepareV20Copy(sourcePath: String, destinationPath: String)

        fun open(dbPath: String): RavenCoreBridge
        fun open(dbPath: String, vaultPort: OsVaultPort): RavenCoreBridge
    }
}
