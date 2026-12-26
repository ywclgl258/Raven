package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.OsVaultPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import uniffi.raven_core.FfiCbzInspectResult
import uniffi.raven_core.FfiCoreHealth
import uniffi.raven_core.FfiDbInvalidationEvent
import uniffi.raven_core.FfiDbInvalidationListener
import uniffi.raven_core.FfiFavoriteRecord
import uniffi.raven_core.FfiFeedPage
import uniffi.raven_core.FfiGalleryDetail
import uniffi.raven_core.FfiGalleryPageInfo
import uniffi.raven_core.FfiGalleryPageRef
import uniffi.raven_core.FfiHomeFeed
import uniffi.raven_core.FfiHomeSection
import uniffi.raven_core.FfiImageValidationResult
import uniffi.raven_core.FfiLibrarySearchHit
import uniffi.raven_core.FfiMediaCard
import uniffi.raven_core.FfiMigrationSummary
import uniffi.raven_core.FfiOsVaultPort
import uniffi.raven_core.FfiPluginSummary
import uniffi.raven_core.FfiProxyStatus
import uniffi.raven_core.FfiProxyStreamRegistration
import uniffi.raven_core.FfiSubtitleTrack
import uniffi.raven_core.FfiVideoDetail
import uniffi.raven_core.FfiVideoStream
import uniffi.raven_core.RavenCoreEngine

internal fun FfiCoreHealth.toSnapshot(): CoreHealthSnapshot = CoreHealthSnapshot(
    coreVersion = coreVersion,
    sqliteVersion = sqliteVersion,
    dbUserVersion = dbUserVersion,
    loadedPluginCount = loadedPluginCount.toInt(),
    targetArch = targetArch,
)

internal fun FfiPluginSummary.toModel(): PluginSummaryModel = PluginSummaryModel(
    id = id,
    name = name,
    primaryKind = primaryKind,
    version = version,
)

internal fun FfiDbInvalidationEvent.toModel(): DbInvalidationEventModel = DbInvalidationEventModel(
    tables = tables,
    timestampMs = timestampMs,
)

internal fun FavoriteRecordModel.toFfi(): FfiFavoriteRecord = FfiFavoriteRecord(
    siteId = siteId,
    kind = kind,
    targetId = targetId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    addedAt = addedAt,
    extra = extra,
)

internal fun FfiLibrarySearchHit.toModel(): LibrarySearchHitModel = LibrarySearchHitModel(
    rowId = rowId,
    source = source,
    siteId = siteId,
    targetId = targetId,
    mediaId = mediaId,
    kind = kind,
    title = title,
    subtitle = subtitle,
    url = url,
    pageNumber = pageNumber,
    positionMs = positionMs,
)

internal fun FfiImageValidationResult.toModel(): ImageValidationModel = ImageValidationModel(
    format = format,
    mimeType = mimeType,
    defaultExtension = defaultExtension,
)

internal fun FfiCbzInspectResult.toModel(): CbzInspectModel = CbzInspectModel(
    pageCount = pageCount.toInt(),
    totalBytes = totalBytes.toLong(),
    bookSha256 = bookSha256,
)

internal fun FfiProxyStatus.toModel(): ProxyStatusModel = ProxyStatusModel(
    running = running,
    port = port.toInt(),
)

internal fun ProxyStreamRequest.toFfi(): FfiProxyStreamRegistration = FfiProxyStreamRegistration(
    streamId = streamId,
    targetUrl = targetUrl,
    headersJson = headersJson,
    contentType = contentType,
    incognito = incognito,
    streamCacheEnabled = streamCacheEnabled,
    seekCacheEnabled = seekCacheEnabled,
    allowUpstream = allowUpstream,
)

internal fun FfiMigrationSummary.toModel(): MigrationSummaryModel = MigrationSummaryModel(
    copiedFiles = copiedFiles.toLong(),
    skippedFiles = skippedFiles.toLong(),
    totalBytes = totalBytes.toLong(),
    verifiedSha256 = verifiedSha256,
    galleryDirsCompleted = galleryDirsCompleted.toLong(),
)

internal fun FfiMediaCard.toModel(): SiteMediaCardModel = SiteMediaCardModel(
    siteId = siteId,
    id = id,
    title = title,
    url = url,
    coverUrl = coverUrl,
    kind = kind,
    subtitle = subtitle,
    durationSeconds = durationSeconds?.toInt(),
    pageCount = pageCount?.toInt(),
    tags = tags,
)

internal fun FfiHomeSection.toModel(): SiteHomeSectionModel = SiteHomeSectionModel(
    id = id,
    title = title,
    items = items.map(FfiMediaCard::toModel),
)

internal fun FfiHomeFeed.toModel(): SiteHomeFeedModel = SiteHomeFeedModel(
    sections = sections.map(FfiHomeSection::toModel),
    hasMore = hasMore,
)

internal fun FfiFeedPage.toModel(): SiteFeedPageModel = SiteFeedPageModel(
    items = items.map(FfiMediaCard::toModel),
    page = page.toInt(),
    hasNext = hasNext,
)

internal fun FfiVideoStream.toModel(): SiteVideoStreamModel = SiteVideoStreamModel(
    label = label,
    url = url,
    qualityHeight = qualityHeight?.toInt(),
    mimeType = mimeType,
    isHls = isHls,
    headersJson = headersJson,
)

internal fun FfiSubtitleTrack.toModel(): SiteSubtitleTrackModel = SiteSubtitleTrackModel(
    label = label,
    language = language,
    url = url,
    mimeType = mimeType,
)

internal fun FfiVideoDetail.toModel(): SiteVideoDetailModel = SiteVideoDetailModel(
    item = item.toModel(),
    description = description,
    authors = authors,
    streams = streams.map(FfiVideoStream::toModel),
    subtitles = subtitles.map(FfiSubtitleTrack::toModel),
)

internal fun FfiGalleryPageRef.toModel(): SiteGalleryPageRefModel = SiteGalleryPageRefModel(
    index = index.toInt(),
    pageUrl = pageUrl,
    thumbnailUrl = thumbnailUrl,
)

internal fun FfiGalleryDetail.toModel(): SiteGalleryDetailModel = SiteGalleryDetailModel(
    item = item.toModel(),
    description = description,
    authors = authors,
    pages = pages.map(FfiGalleryPageRef::toModel),
    totalPages = totalPages.toInt(),
)

internal fun FfiGalleryPageInfo.toModel(): SiteGalleryPageInfoModel = SiteGalleryPageInfoModel(
    index = index.toInt(),
    pageUrl = pageUrl,
    imageUrl = imageUrl,
    originalUrl = originalUrl,
    headersJson = headersJson,
)

internal class FfiVaultPortAdapter(
    private val port: OsVaultPort,
) : FfiOsVaultPort {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        port.encrypt(plaintext, associatedData)

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
        port.decrypt(ciphertext, associatedData)
}

internal class UniffiBridgeDelegate(
    private val engine: RavenCoreEngine,
) : AutoCloseable {
    private val invalidationFlow = MutableSharedFlow<DbInvalidationEventModel>(extraBufferCapacity = 64)
    private val subscriptionId: ULong = engine.subscribeDbInvalidation(
        object : FfiDbInvalidationListener {
            override fun onInvalidated(event: FfiDbInvalidationEvent) {
                invalidationFlow.tryEmit(event.toModel())
            }
        },
    )

    val dbInvalidations: Flow<DbInvalidationEventModel> = invalidationFlow.asSharedFlow()

    fun healthCheck(): CoreHealthSnapshot = engine.healthCheck().toSnapshot()
    fun kvPut(key: String, value: String) = engine.kvPut(key, value)
    fun kvGet(key: String): String? = engine.kvGet(key)
    fun listPlugins(): List<PluginSummaryModel> = engine.listPlugins().map { it.toModel() }
    fun setSystemProxy(proxyUrl: String?, bypassHosts: List<String>) =
        engine.setSystemProxy(proxyUrl, bypassHosts)

    fun setVaultPort(vaultPort: OsVaultPort) = engine.setVaultPort(FfiVaultPortAdapter(vaultPort))
    fun hasVaultPort(): Boolean = engine.hasVaultPort()
    fun vaultSealUtf8(plaintext: String, aad: String): String = engine.vaultSealUtf8(plaintext, aad)
    fun vaultOpenUtf8(ciphertext: String, aad: String): String = engine.vaultOpenUtf8(ciphertext, aad)
    fun encryptBackupV2(payloadJson: String, passphrase: String): ByteArray =
        engine.encryptBackupV2(payloadJson, passphrase)
    fun decryptBackupAny(blob: ByteArray, passphrase: String): String =
        engine.decryptBackupAny(blob, passphrase)
    fun hashPinV2(pin: String): String = engine.hashPinV2(pin)
    fun verifyPin(pin: String, storedRecordJson: String): Boolean =
        engine.verifyPin(pin, storedRecordJson)

    fun settingPutString(key: String, value: String) = engine.settingPutString(key, value)
    fun settingGetString(key: String): String? = engine.settingGetString(key)
    fun settingPutBool(key: String, value: Boolean) = engine.settingPutBool(key, value)
    fun settingGetBool(key: String): Boolean? = engine.settingGetBool(key)
    fun isDatastoreV1Migrated(): Boolean = engine.isDatastoreV1Migrated()
    fun markDatastoreV1Migrated() = engine.markDatastoreV1Migrated()
    fun setGlobalIncognito(enabled: Boolean) = engine.setGlobalIncognito(enabled)
    fun setSiteIncognito(siteId: String, enabled: Boolean) = engine.setSiteIncognito(siteId, enabled)
    fun isIncognito(siteId: String): Boolean = engine.isIncognito(siteId)
    fun setHiddenSites(siteIds: List<String>) = engine.setHiddenSites(siteIds)
    fun setHiddenShelves(shelfIds: List<String>) = engine.setHiddenShelves(shelfIds)
    fun upsertFavorite(record: FavoriteRecordModel) = engine.upsertFavorite(record.toFfi())
    fun deleteFavorite(siteId: String, kind: String, targetId: String) =
        engine.deleteFavorite(siteId, kind, targetId)
    fun searchLibrary(query: String, limit: Int): List<LibrarySearchHitModel> =
        engine.searchLibrary(query, limit.coerceAtLeast(0).toUInt()).map { it.toModel() }

    fun validateImageBytes(bytes: ByteArray): ImageValidationModel =
        engine.validateImageBytes(bytes).toModel()
    fun unscrambleJmImage(
        bytes: ByteArray,
        chapterId: Long,
        filenameStem: String,
        outputFormat: String,
    ): ByteArray = engine.unscrambleJmImage(bytes, chapterId, filenameStem, outputFormat)
    fun inspectCbzFile(path: String): CbzInspectModel = engine.inspectCbzFile(path).toModel()
    fun migrateStoragePrivateToShared(privateRoot: String, sharedRoot: String): MigrationSummaryModel =
        engine.migrateStoragePrivateToShared(privateRoot, sharedRoot).toModel()

    suspend fun loadWasmPlugin(wasmBytes: ByteArray): PluginSummaryModel =
        engine.loadWasmPlugin(wasmBytes).toModel()
    suspend fun pingPlugin(siteId: String, input: String): String =
        engine.pingPlugin(siteId, input)
    suspend fun pluginLoadHome(siteId: String, language: String): SiteHomeFeedModel =
        engine.pluginLoadHome(siteId, language).toModel()
    suspend fun pluginSearch(
        siteId: String,
        query: String,
        sort: String,
        page: Int,
        language: String,
    ): SiteFeedPageModel = engine.pluginSearch(siteId, query, sort, page.coerceAtLeast(1).toUInt(), language).toModel()
    suspend fun pluginLoadVideoDetail(siteId: String, url: String): SiteVideoDetailModel =
        engine.pluginLoadVideoDetail(siteId, url).toModel()
    suspend fun pluginLoadGalleryDetail(siteId: String, url: String): SiteGalleryDetailModel =
        engine.pluginLoadGalleryDetail(siteId, url).toModel()
    suspend fun pluginLoadGalleryPage(
        siteId: String,
        pageUrl: String,
        preferOriginal: Boolean,
    ): SiteGalleryPageInfoModel = engine.pluginLoadGalleryPage(siteId, pageUrl, preferOriginal).toModel()
    suspend fun startMediaProxy(): ProxyStatusModel = engine.startMediaProxy().toModel()
    suspend fun stopMediaProxy() = engine.stopMediaProxy()
    suspend fun registerProxyStream(request: ProxyStreamRequest): String =
        engine.registerProxyStream(request.toFfi())
    suspend fun unregisterProxyStream(streamId: String) = engine.unregisterProxyStream(streamId)

    override fun close() {
        runCatching { engine.unsubscribeDbInvalidation(subscriptionId) }
        engine.close()
    }
}
