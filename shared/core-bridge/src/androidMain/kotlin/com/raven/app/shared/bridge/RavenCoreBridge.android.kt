package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.AuthBrowserRequest
import android.content.ContentResolver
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
    actual fun browseNavigation(catalog: List<PluginSummaryModel>?, current: String?): BrowseNavigationModel =
        delegate.browseNavigation(catalog, current)
    actual fun beginCrossSearch(query: String, catalog: List<PluginSummaryModel>?, kind: String?): CrossSearchSession =
        delegate.beginCrossSearch(query, catalog, kind)
    actual fun backgroundInbox(): BackgroundInboxModel =
        delegate.backgroundInbox()
    actual fun backgroundSearchEnabled(): Boolean =
        delegate.backgroundSearchEnabled()
    actual fun setBackgroundSearch(enabled: Boolean) =
        delegate.setBackgroundSearch(enabled)
    actual fun openOfflineWork(siteId: String, mediaId: String, kind: String?): OpenedWorkModel =
        delegate.openOfflineWork(siteId, mediaId, kind)
    actual fun searchInbox(): InboxSnapshotModel =
        delegate.searchInbox()
    actual fun openInboxItem(id: String): OpenedWorkModel =
        delegate.openInboxItem(id)
    actual suspend fun refreshSearch(id: String, background: Boolean): Int =
        delegate.refreshSearch(id, background)
    actual fun forgetSearch(id: String) =
        delegate.forgetSearch(id)
    actual fun activeVideoVisible(siteId: String, mediaId: String): Boolean =
        delegate.activeVideoVisible(siteId, mediaId)
    actual fun activeAudioVisible(siteId: String, mediaId: String): Boolean =
        delegate.activeAudioVisible(siteId, mediaId)

    actual fun siteAuth(siteId: String): SiteAuthMode = delegate.siteAuth(siteId)
    actual fun browserLogin(siteId: String): AuthBrowserRequest? = delegate.browserLogin(siteId)
    actual fun rememberBrowseSite(siteId: String) = delegate.rememberBrowseSite(siteId)
    actual fun directoryScopes(siteId: String): List<DirectoryScopeModel> = delegate.directoryScopes(siteId)
    actual suspend fun directoryPage(siteId: String, key: String, page: Int): DirectoryPageModel =
        delegate.directoryPage(siteId, key, page)
    actual fun setSystemProxy(proxyUrl: String?, bypassHosts: List<String>) =
        delegate.setSystemProxy(proxyUrl, bypassHosts)

    fun setAccountPort(reader: (String, String, Boolean) -> HostAccount) = delegate.setAccountPort(reader)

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
    fun setPlatformPrivacy(global: Boolean, privateSites: List<String>, hiddenSites: List<String>) =
        delegate.setPlatformPrivacy(global, privateSites, hiddenSites)

    actual fun setGlobalIncognito(enabled: Boolean) = delegate.setGlobalIncognito(enabled)
    actual fun setSiteIncognito(siteId: String, enabled: Boolean) = delegate.setSiteIncognito(siteId, enabled)
    actual fun isIncognito(siteId: String): Boolean = delegate.isIncognito(siteId)
    actual fun setHiddenSites(siteIds: List<String>) = delegate.setHiddenSites(siteIds)
    actual fun setHiddenShelves(shelfIds: List<String>) = delegate.setHiddenShelves(shelfIds)
    actual fun privacySettings(): PrivacySettingsModel = delegate.privacySettings()
    actual fun setSiteHidden(siteId: String, hidden: Boolean) = delegate.setSiteHidden(siteId, hidden)
    actual fun setShelfHidden(shelfId: String, hidden: Boolean) = delegate.setShelfHidden(shelfId, hidden)
    actual fun librarySnapshot(): LibrarySnapshotModel = delegate.librarySnapshot()
    actual fun createLibraryShelf(name: String): LibraryShelfModel = delegate.createLibraryShelf(name)
    actual fun deleteLibraryShelf(id: String): Boolean = delegate.deleteLibraryShelf(id)
    actual fun setShelfFavorite(id: String, item: ShelfItemKey, add: Boolean) = delegate.setShelfFavorite(id, item, add)
    actual fun saveSmartShelf(rule: SmartShelfModel) = delegate.saveSmartShelf(rule)
    actual fun deleteSmartShelf(id: String) = delegate.deleteSmartShelf(id)
    actual fun saveSubscriptionTotal(item: LibrarySubscriptionModel) = delegate.saveSubscriptionTotal(item)
    actual fun markSubscriptionRead(item: LibrarySubscriptionModel) = delegate.markSubscriptionRead(item)
    actual fun markAllSubscriptionsRead() = delegate.markAllSubscriptionsRead()

    fun enableLocalDocuments(resolver: ContentResolver) = delegate.setDocumentPort(AndroidBookDocuments(resolver))

    actual fun importLocalBook(location: String): FavoriteRecordModel = delegate.importLocalBook(location)
    actual suspend fun openReader(work: OpenedWorkModel, chapterId: String?): ReaderContentModel =
        delegate.openReader(work, chapterId)
    actual fun openFavorite(siteId: String, kind: String, targetId: String): OpenedWorkModel =
        delegate.openFavorite(siteId, kind, targetId)
    actual fun configureAudioDownloads(directory: String) = delegate.configureAudioDownloads(directory)
    suspend fun scheduleFileDownloads(submitAndAwait: suspend (String, Long) -> Unit) =
        delegate.scheduleFileDownloads(submitAndAwait)

    suspend fun handleFileWakeup(id: String, ensureLoaded: suspend (String) -> Unit): Boolean =
        delegate.handleFileWakeup(id, ensureLoaded)

    actual fun pendingAudioDownloads(): List<AudioDownloadJob> = delegate.pendingAudioDownloads()
    actual fun openSmartRecord(shelfId: String, key: ShelfItemKey): OpenedWorkModel =
        delegate.openSmartRecord(shelfId, key)
    actual fun previewSharedText(text: String): SharedLinkPreview = delegate.previewSharedText(text)
    actual fun openSharedText(text: String): OpenedWorkModel = delegate.openSharedText(text)
    actual fun openLatestWork(readingOnly: Boolean): OpenedWorkModel = delegate.openLatestWork(readingOnly)
    actual fun toggleGlobalIncognito(): Boolean = delegate.toggleGlobalIncognito()
    actual fun openBrowseCard(siteId: String, mediaId: String, title: String, kind: String, url: String): OpenedWorkModel =
        delegate.openBrowseCard(siteId, mediaId, title, kind, url)
    actual suspend fun resolvePlayback(work: OpenedWorkModel): PlaybackModel =
        delegate.resolvePlayback(work)
    actual fun openDownload(id: String): OpenedWorkModel = delegate.openDownload(id)
    actual fun listLibraryDownloads(): List<LibraryDownloadModel> = delegate.listLibraryDownloads()
    actual fun saveLibraryDownload(item: LibraryDownloadModel) = delegate.saveLibraryDownload(item)
    actual fun changeDownloadStatus(id: String, newStatus: String, fraction: Float?) =
        delegate.changeDownloadStatus(id, newStatus, fraction)
    actual fun pinLibraryDownload(id: String, pinned: Boolean) = delegate.pinLibraryDownload(id, pinned)
    actual fun cleanupCompletedDownloads(): Int = delegate.cleanupCompletedDownloads()

    actual fun listFavorites(): List<FavoriteRecordModel> = delegate.listFavorites()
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

    internal actual suspend fun loadWasmPlugin(
        wasmBytes: ByteArray,
        expectedId: String,
        expectedKind: String,
    ): PluginSummaryModel = delegate.loadWasmPlugin(wasmBytes, expectedId, expectedKind)
    actual suspend fun pingPlugin(siteId: String, input: String): String =
        delegate.pingPlugin(siteId, input)
    actual suspend fun browsePage(request: BrowseRequestModel): BrowsePageModel = delegate.browsePage(request)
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
        actual fun beginV20Cutover(sourcePath: String, destinationPath: String): AutoCloseable =
            uniffi.raven_core.beginV20Cutover(sourcePath, destinationPath)

        actual fun inspectV20Rollback(sourcePath: String, destinationPath: String): RollbackInspection =
            uniffi.raven_core.inspectV20Rollback(sourcePath, destinationPath).toInspection()

        actual fun prepareV20Copy(sourcePath: String, destinationPath: String) =
            uniffi.raven_core.prepareV20Copy(sourcePath, destinationPath)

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
