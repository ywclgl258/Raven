package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.OsVaultPort
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import uniffi.raven_core.FfiAudioJob
import uniffi.raven_core.FfiFileWakeup
import uniffi.raven_core.FfiBrowseItemRef
import uniffi.raven_core.FfiBrowseRequest
import uniffi.raven_core.FfiCbzInspectResult
import uniffi.raven_core.FfiCoreHealth
import uniffi.raven_core.FfiDbInvalidationEvent
import uniffi.raven_core.FfiDbInvalidationListener
import uniffi.raven_core.FfiFavoriteRecord
import uniffi.raven_core.FfiFeedPage
import uniffi.raven_core.FfiGalleryDetail
import uniffi.raven_core.FfiDocumentPort
import uniffi.raven_core.FfiGalleryPageInfo
import uniffi.raven_core.FfiGalleryPageRef
import uniffi.raven_core.FfiHomeFeed
import uniffi.raven_core.FfiHomeSection
import uniffi.raven_core.FfiImageValidationResult
import uniffi.raven_core.FfiLibraryDownload
import uniffi.raven_core.FfiLibrarySearchHit
import uniffi.raven_core.FfiLibraryShelf
import uniffi.raven_core.FfiLibrarySubscription
import uniffi.raven_core.FfiShelfItemKey
import uniffi.raven_core.FfiSearchBatch
import uniffi.raven_core.FfiMediaCard
import uniffi.raven_core.FfiMigrationSummary
import uniffi.raven_core.FfiLocalBook
import uniffi.raven_core.FfiOpenedWork
import uniffi.raven_core.FfiAccountPort
import uniffi.raven_core.FfiPageAccount
import uniffi.raven_core.FfiOsVaultPort
import uniffi.raven_core.FfiPluginSummary
import uniffi.raven_core.FfiProxyStatus
import uniffi.raven_core.FfiProxyStreamRegistration
import uniffi.raven_core.FfiRollbackChange
import uniffi.raven_core.FfiRollbackInspection
import uniffi.raven_core.FfiSubtitleTrack
import uniffi.raven_core.FfiAudioOffer
import uniffi.raven_core.FfiVideoDetail
import uniffi.raven_core.FfiVideoStream
import uniffi.raven_core.RavenCoreEngine

private fun FfiRollbackChange.toChange() = RollbackChange(table, added, updated, removed)

internal fun FfiRollbackInspection.toInspection(): RollbackInspection = try {
    RollbackInspection(
        v20 = v20Changes().map { it.toChange() },
        v21 = v21Changes().map { it.toChange() },
        shared = sharedComparisons().map {
            RollbackComparison(
                table = it.table,
                onlyV20 = it.onlyV20,
                onlyV21 = it.onlyV21,
                sameResult = it.sameResult,
                differentWrites = it.differentWrites,
                deleteVsWrite = it.deleteVsWrite,
                differentBaselines = it.differentBaselines,
            )
        },
        lease = this,
    )
} catch (failure: Throwable) {
    close()
    throw failure
}

private fun FfiShelfItemKey.toModel() = ShelfItemKey(siteId, kind, targetId)

private fun FfiLibraryShelf.toModel() = LibraryShelfModel(
    id, name, createdAtMs, isSystem, hidden, items.mapTo(linkedSetOf()) { it.toModel() },
)

private fun FfiLibraryDownload.toModel() = LibraryDownloadModel(
    id, siteId, mediaId, title, kind, status, progress, pinnedKeep, storageLocation, sizeBytes, localPath,
)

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

private fun FfiOpenedWork.toModel(): OpenedWorkModel = OpenedWorkModel(
    siteId = siteId,
    mediaId = mediaId,
    title = title,
    kind = kind,
    route = WorkRoute.valueOf(route.name),
    url = url,
    audioTracks = audioTracks.map { LocalAudioTrack(it.label, it.url) },
    book = book?.toModel(),
)

private fun FfiLocalBook.toModel() = LocalBookModel(
    pageCount = pageCount().toInt(),
    cacheId = cacheId(),
    readPage = { index -> readPage(index.toUInt()) },
    release = { close() },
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

internal fun FfiFavoriteRecord.toModel(): FavoriteRecordModel = FavoriteRecordModel(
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
    siteId = siteId,
)

internal fun FfiMigrationSummary.toModel(): MigrationSummaryModel = MigrationSummaryModel(
    copiedFiles = copiedFiles.toLong(),
    skippedFiles = skippedFiles.toLong(),
    totalBytes = totalBytes.toLong(),
    verifiedSha256 = verifiedSha256,
    galleryDirsCompleted = galleryDirsCompleted.toLong(),
)

private fun FfiSearchBatch.toModel() = SearchBatchModel(items.map(FfiMediaCard::toModel), pending, failed, hasMore)

private fun List<PluginSummaryModel>.toNativeCatalog() = map { FfiPluginSummary(it.id, it.name, it.primaryKind, it.version) }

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

private fun FfiAudioOffer.toModel(engine: RavenCoreEngine): AudioOfferModel = AudioOfferModel(
    id = id(),
    trackCount = trackCount().toInt(),
    enqueue = { engine.enqueueAudio(this) },
    release = this::close,
)

private fun FfiVideoDetail.toModel(engine: RavenCoreEngine): SiteVideoDetailModel = SiteVideoDetailModel(
    audioOffer = audioOffer?.toModel(engine),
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
    private val sequence = AtomicLong()
    private val invalidationFlow = MutableSharedFlow<Pair<Long, DbInvalidationEventModel>>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val subscriptionId: ULong = engine.subscribeDbInvalidation(
        object : FfiDbInvalidationListener {
            override fun onInvalidated(event: FfiDbInvalidationEvent) {
                invalidationFlow.tryEmit(sequence.incrementAndGet() to event.toModel())
            }
        },
    )

    val dbInvalidations: Flow<DbInvalidationEventModel> = flow {
        // The native dispatcher is serial. Each collector detects its own gaps independently.
        var previous = sequence.get()
        invalidationFlow.collect { (number, event) ->
            val missed = number > previous + 1
            previous = number
            emit(if (missed) event.copy(tables = emptyList()) else event)
        }
    }

    fun healthCheck(): CoreHealthSnapshot = engine.healthCheck().toSnapshot()
    fun kvPut(key: String, value: String) = engine.kvPut(key, value)
    fun kvGet(key: String): String? = engine.kvGet(key)
    fun listPlugins(): List<PluginSummaryModel> = engine.listPlugins().map { it.toModel() }
    fun browseNavigation(catalog: List<PluginSummaryModel>?, current: String?): BrowseNavigationModel {
        val plan = engine.browseNavigation(
            catalog?.toNativeCatalog(),
            current,
        )
        return BrowseNavigationModel(
            sites = plan.sites.map { BrowseSiteModel(it.plugin.toModel(), it.incognito) },
            selected = plan.selected,
        )
    }

    fun beginCrossSearch(query: String, catalog: List<PluginSummaryModel>?, kind: String?): CrossSearchSession {
        val search = engine.beginCrossSearch(query, catalog?.toNativeCatalog(), kind)
        return CrossSearchSession(
            plan = { retry -> search.plan(retry).toModel() },
            next = { loaded -> engine.searchBatch(search, loaded).toModel() },
            follow = { site -> search.followSite(site) },
            handle = search,
        )
    }

    fun searchInbox(): InboxSnapshotModel {
        val snapshot = engine.searchInbox()
        return InboxSnapshotModel(
            snapshot.follows.map { FollowedSearchModel(it.id, it.siteId, it.query) },
            snapshot.entries.map { InboxEntryModel(it.id, it.siteId, it.source, it.title, it.read, it.canOpen) },
        )
    }

    fun openInboxItem(id: String): OpenedWorkModel = engine.openInboxItem(id).toModel()
    suspend fun refreshSearch(id: String, background: Boolean): Int = engine.refreshSearch(id, background).toInt()
    fun backgroundSearchEnabled(): Boolean = engine.backgroundSearchEnabled()
    fun setBackgroundSearch(enabled: Boolean) = engine.setBackgroundSearch(enabled)
    fun backgroundInbox(): BackgroundInboxModel {
        val inbox = engine.backgroundInbox()
        return BackgroundInboxModel(
            inbox.follows.map { BackgroundSourceModel(it.id, it.siteId) },
            inbox.unread.toInt(),
        )
    }
    fun openOfflineWork(siteId: String, mediaId: String, kind: String?): OpenedWorkModel =
        engine.openOfflineWork(siteId, mediaId, kind).toModel()
    fun forgetSearch(id: String) = engine.forgetSearch(id)
    fun activeVideoVisible(siteId: String, mediaId: String): Boolean = engine.activeVideoVisible(siteId, mediaId)
    fun activeAudioVisible(siteId: String, mediaId: String): Boolean = engine.activeAudioVisible(siteId, mediaId)

    fun siteAuth(siteId: String): SiteAuthMode = SiteAuthMode.valueOf(engine.siteAuth(siteId).name)
    fun browserLogin(siteId: String): AuthBrowserRequest? = engine.browserLogin(siteId)?.let { login ->
        AuthBrowserRequest(
            siteId = login.siteId,
            loginUrl = login.loginUrl,
            targetUrl = login.targetUrl,
            allowedHosts = login.allowedHosts.toSet(),
            requiredCookies = login.requiredCookies.toSet(),
            optionalCookies = login.optionalCookies.toSet(),
        )
    }

    fun rememberBrowseSite(siteId: String) = engine.rememberBrowseSite(siteId)
    fun directoryScopes(siteId: String): List<DirectoryScopeModel> =
        engine.directoryScopes(siteId).map { DirectoryScopeModel(it.key, it.label) }

    suspend fun directoryPage(siteId: String, key: String, page: Int): DirectoryPageModel {
        val result = engine.directoryPage(siteId, key, page.toUInt())
        return DirectoryPageModel(
            entries = result.entries.map { entry ->
                DirectoryEntryModel(
                    id = entry.id,
                    name = entry.name,
                    count = entry.count?.toLong(),
                    target = entry.target?.let { filter ->
                        DirectoryTargetModel(
                            siteId = siteId,
                            title = entry.name,
                            query = filter.query,
                            sectionId = filter.sectionId,
                            category = filter.category,
                            scope = filter.scope,
                        )
                    },
                )
            },
            nextPage = result.nextPage?.toInt(),
        )
    }

    fun setSystemProxy(proxyUrl: String?, bypassHosts: List<String>) =
        engine.setSystemProxy(proxyUrl, bypassHosts)

    fun setAccountPort(reader: (String, String, Boolean) -> HostAccount) {
        engine.setAccountPort(object : FfiAccountPort {
            override fun accountForPage(siteId: String, pageUrl: String, api: Boolean): FfiPageAccount {
                try {
                    val account = reader(siteId, pageUrl, api)
                    return FfiPageAccount(account.epoch, account.cookies, account.token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    throw uniffi.raven_core.CoreFfiException.Internal("Account provider unavailable")
                }
            }
        })
    }

    fun setDesktopUnlocked(enabled: Boolean) = engine.setDesktopUnlocked(enabled)
    fun desktopSessionEpoch(): Long = engine.desktopSessionEpoch()
    fun desktopAccountChanged() = engine.desktopAccountChanged()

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
    fun setPlatformPrivacy(global: Boolean, privateSites: List<String>, hiddenSites: List<String>) =
        engine.setPlatformPrivacy(global, privateSites, hiddenSites)

    fun setGlobalIncognito(enabled: Boolean) = engine.setGlobalIncognito(enabled)
    fun setSiteIncognito(siteId: String, enabled: Boolean) = engine.setSiteIncognito(siteId, enabled)
    fun isIncognito(siteId: String): Boolean = engine.isIncognito(siteId)
    fun setHiddenSites(siteIds: List<String>) = engine.setHiddenSites(siteIds)
    fun setHiddenShelves(shelfIds: List<String>) = engine.setHiddenShelves(shelfIds)
    fun privacySettings(): PrivacySettingsModel = engine.privacySettings().run {
        PrivacySettingsModel(
            globalIncognito = globalIncognito,
            siteIncognitoIds = siteIncognitoIds.toSet(),
            hiddenSiteIds = hiddenSiteIds.toSet(),
            hiddenShelfIds = hiddenShelfIds.toSet(),
        )
    }
    fun setSiteHidden(siteId: String, hidden: Boolean) = engine.setSiteHidden(siteId, hidden)
    fun setShelfHidden(shelfId: String, hidden: Boolean) = engine.setShelfHidden(shelfId, hidden)
    fun setDocumentPort(port: FfiDocumentPort) = engine.setDocumentPort(port)
    fun importLocalBook(location: String): FavoriteRecordModel = engine.importLocalBook(location).toModel()

    suspend fun openReader(work: OpenedWorkModel, chapterId: String?): ReaderContentModel {
        val chapter = if (work.route == WorkRoute.LOCAL_READER && work.kind == "SERIAL_COMIC" && work.book == null) {
            engine.openOfflineComicChapter(work.siteId, work.mediaId, work.title, chapterId)
        } else null
        val result = chapter?.content ?: when (work.route) {
            WorkRoute.LOCAL_READER -> if (work.kind == "NOVEL") {
                engine.openOfflineNovel(work.siteId, work.mediaId, chapterId)
            } else {
                require(chapterId == null || chapterId == work.mediaId)
                val count = checkNotNull(work.book).pageCount
                engine.localReader(work.siteId, work.mediaId, work.title, work.kind, count.toUInt())
            }
            WorkRoute.LIVE_READER -> engine.openLiveReader(
                work.siteId, work.mediaId, work.title, work.kind, work.url, chapterId,
            )
            else -> error("此作品无法在阅读器中打开")
        }
        val target = result.target
        return ReaderContentModel(
            title = target.title,
            chapter = target.chapter?.let { ReaderChapterModel(it.id, it.title) },
            chapters = result.chapters.map { ReaderChapterModel(it.id, it.title) },
            paragraphs = result.paragraphs,
            novelOffer = result.novelOffer?.let { offer ->
                NovelOfferModel(offer.id, offer.chapterCount.toInt()) { engine.enqueueNovel(target, offer) }
            },
            pageUrls = result.pageUrls,
            totalPages = target.totalPages.toInt(),
            resumeIndex = result.resumeIndex.toInt(),
            saveProgress = { index -> engine.saveReaderProgress(target, index.toUInt()) },
            readImage = { url, original, reload -> engine.loadReaderImage(target, url, original, reload) },
            chapterBook = chapter?.book?.toModel(),
        )
    }

    fun openFavorite(siteId: String, kind: String, targetId: String): OpenedWorkModel =
        engine.openFavorite(siteId, kind, targetId).toModel()
    fun configureAudioDownloads(directory: String) = engine.configureAudioDownloads(directory)

    fun pendingAudioDownloads(): List<AudioDownloadJob> = engine.pendingAudioDownloads().map { job ->
        AudioDownloadJob(job.id, job.siteId, job.delayMs) { ensureLoaded -> executeFile(job, ensureLoaded) }
    }

    private suspend fun executeFile(job: FfiAudioJob, ensureLoaded: suspend (String) -> Unit) {
        currentCoroutineContext().ensureActive()
        try {
            ensureLoaded(job.siteId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            engine.failAudioDownload(job)
            return
        }
        currentCoroutineContext().ensureActive()
        engine.runAudioDownload(job)
    }

    suspend fun processFileQueue(ensureLoaded: suspend (String) -> Unit) {
        engine.watchFileQueue().use { queue ->
            while (true) executeFile(queue.nextReadyFile(), ensureLoaded)
        }
    }

    suspend fun scheduleFileDownloads(submitAndAwait: suspend (String, Long) -> Unit) {
        engine.watchFileQueue().use { queue ->
            coroutineScope {
                while (true) {
                    queue.nextFileSchedule().forEach { job ->
                        currentCoroutineContext().ensureActive()
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                submitAndAwait(job.id, job.delayMs)
                            } finally {
                                queue.fileScheduleFinished(job.id)
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun handleFileWakeup(id: String, ensureLoaded: suspend (String) -> Unit): Boolean =
        when (val action = engine.fileWakeup(id)) {
            FfiFileWakeup.Complete -> true
            FfiFileWakeup.Retry -> false
            is FfiFileWakeup.Run -> {
                executeFile(action.job, ensureLoaded)
                engine.fileWakeup(id) == FfiFileWakeup.Complete
            }
        }

    fun openSmartRecord(shelfId: String, key: ShelfItemKey): OpenedWorkModel =
        engine.openSmartRecord(shelfId, FfiShelfItemKey(key.siteId, key.kind, key.targetId)).toModel()

    fun previewSharedText(text: String): SharedLinkPreview =
        engine.previewSharedText(text).let { SharedLinkPreview(it.siteIds, it.host) }

    fun openSharedText(text: String): OpenedWorkModel = engine.openSharedText(text).toModel()

    fun openLatestWork(readingOnly: Boolean): OpenedWorkModel = engine.openLatestWork(readingOnly).toModel()

    fun toggleGlobalIncognito(): Boolean = engine.toggleGlobalIncognito()

    fun openBrowseCard(siteId: String, mediaId: String, title: String, kind: String, url: String): OpenedWorkModel =
        engine.openBrowseCard(siteId, mediaId, title, kind, url).toModel()

    suspend fun resolvePlayback(work: OpenedWorkModel): PlaybackModel {
        val selected = engine.resolvePlayback(work.siteId, work.mediaId, work.title, work.kind, work.url)
        return PlaybackModel(
            request = VideoMediaRequest(
                streamUrl = selected.streamUrl,
                title = selected.title,
                headers = selected.headers,
                subtitles = selected.subtitles.map { VideoSubtitleTrack(it.id, it.label, it.language, it.url, external = true, mimeType = it.mimeType) },
                siteId = selected.siteId,
                streamId = selected.streamId,
                isHls = selected.isHls,
                incognito = selected.incognito,
            ),
            audioOffer = selected.audioOffer?.toModel(engine),
        )
    }

    fun openDownload(id: String): OpenedWorkModel = engine.openDownload(id).toModel()

    fun librarySnapshot(): LibrarySnapshotModel = engine.librarySnapshot().run {
        LibrarySnapshotModel(
            favorites = favorites.map { it.toModel() },
            downloads = downloads.map { it.toModel() },
            shelves = shelves.map { it.toModel() },
            smartShelves = smartShelves.map { rule ->
                SmartShelfModel(
                    rule.id, rule.name, rule.siteId, rule.kind, rule.titleKeyword, rule.rule,
                    orderedMatches = rule.matches.map { it.toModel() },
                    downloadIds = rule.downloadKeys.entries.associate { (id, key) -> key.toModel() to id },
                    recordTitles = rule.records.associate { it.key.toModel() to it.title },
                    totalMatches = rule.totalMatches,
                )
            },
            subscriptions = subscriptions.map {
                LibrarySubscriptionModel(it.id, it.siteId, it.title, it.unreadCount, it.lastUpdatedMs, it.sourceKind)
            },
            hiddenShelfIds = hiddenShelfIds.toSet(),
            stats = stats.run {
                LibraryStatsModel(
                    favoriteCount, shelfCount, smartShelfCount, downloadTotalCount, downloadCompletedCount,
                    downloadPinnedCount, downloadTotalBytes, unreadSubscriptionCount, favoritesByKind, favoritesBySite,
                )
            },
        )
    }

    fun createLibraryShelf(name: String) = engine.createLibraryShelf(name).toModel()
    fun deleteLibraryShelf(id: String) = engine.deleteLibraryShelf(id)
    fun setShelfFavorite(id: String, item: ShelfItemKey, add: Boolean) =
        engine.setShelfFavorite(id, FfiShelfItemKey(item.siteId, item.kind, item.targetId), add)
    fun saveSmartShelf(rule: SmartShelfModel) = engine.saveSmartShelf(
        rule.id, rule.name, rule.siteId, rule.kind, rule.titleKeyword,
    )
    fun deleteSmartShelf(id: String) = engine.deleteSmartShelf(id)
    fun saveSubscriptionTotal(item: LibrarySubscriptionModel) = engine.saveSubscriptionTotal(
        FfiLibrarySubscription(item.id, item.siteId, item.title, item.unreadCount, item.lastUpdatedMs, item.sourceKind),
    )
    fun markSubscriptionRead(item: LibrarySubscriptionModel) =
        engine.markSubscriptionRead(item.siteId, item.sourceKind, item.id)
    fun markAllSubscriptionsRead() = engine.markAllSubscriptionsRead()

    fun listLibraryDownloads(): List<LibraryDownloadModel> = engine.listLibraryDownloads().map { it.toModel() }

    fun saveLibraryDownload(item: LibraryDownloadModel) = engine.saveLibraryDownload(
        FfiLibraryDownload(
            item.id, item.siteId, item.mediaId, item.title, item.kind, item.status, item.progress,
            item.pinnedKeep, item.storageLocation, item.sizeBytes, item.localPath,
        ),
    )

    fun changeDownloadStatus(id: String, newStatus: String, fraction: Float?) =
        engine.changeDownloadStatus(id, newStatus, fraction)
    fun pinLibraryDownload(id: String, pinned: Boolean) = engine.pinLibraryDownload(id, pinned)
    fun cleanupCompletedDownloads(): Int = engine.cleanupCompletedDownloads().toInt()

    fun listFavorites(): List<FavoriteRecordModel> = engine.listFavorites().map { it.toModel() }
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

    suspend fun loadWasmPlugin(wasmBytes: ByteArray, expectedId: String, expectedKind: String): PluginSummaryModel =
        engine.loadWasmPlugin(wasmBytes, expectedId, expectedKind).toModel()
    suspend fun pingPlugin(siteId: String, input: String): String =
        engine.pingPlugin(siteId, input)
    suspend fun browsePage(request: BrowseRequestModel): BrowsePageModel {
        require(request.page > 0)
        val result = engine.browsePage(
            FfiBrowseRequest(
                siteId = request.siteId,
                language = request.language,
                query = request.query,
                sort = request.sort,
                kind = request.kind,
                tags = request.tags,
                page = request.page.toUInt(),
                cursor = request.cursor,
                existing = request.existing.map { FfiBrowseItemRef(it.id, it.title) },
                knownTags = request.knownTags,
                sectionId = request.sectionId,
                category = request.category,
                scope = request.scope,
            ),
        )
        return BrowsePageModel(
            sections = result.sections.map { BrowseSectionModel(it.id, it.title, it.indices.map(UInt::toInt)) },
            items = result.items.map(FfiMediaCard::toModel),
            order = result.order.map(UInt::toInt),
            page = result.page.toInt(),
            nextPage = result.nextPage?.toInt(),
            nextCursor = result.nextCursor,
            availableTags = result.availableTags,
        )
    }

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
        engine.pluginLoadVideoDetail(siteId, url).toModel(engine)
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

/** Ephemeral vault snapshot. Keep credentials out of equality, logs and UI models. */
class HostAccount(
    val epoch: Long,
    val cookies: Map<String, String> = emptyMap(),
    val token: String? = null,
)
