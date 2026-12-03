package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.DuplicateBookCandidate
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * Manages the 256 MiB LRU reading cache, permanent downloaded book storage, atomic `.part` writes,
 * device-aware `inSampleSize` decoding, JMComic strip unscrambling, EH `?nl=` error recovery
 * via [GallerySource.reloadUrlOnError], and single-page cache self-healing.
 */
class GalleryPageRepository(
    private val context: Context?,
    imageClient: OkHttpClient,
    private val storageRootManager: StorageRootManager,
    private val localLibraryImporter: LocalLibraryImporter,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val unscrambler: JmcomicBitmapUnscrambler = JmcomicBitmapUnscrambler(),
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    cacheRootOverride: File? = null,
    private val requireAndroidImageDecoder: Boolean = true,
    hostPacer: HostPacer? = null,
    errorReporter: SiteErrorReporter? = null,
    private val isIncognito: (SiteId?) -> Boolean = { false },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val readingCacheBaseDir: File = cacheRootOverride
        ?: File(
            checkNotNull(context?.applicationContext?.cacheDir) { "Context or cacheRootOverride required" },
            "gallery-cache",
        )

    private val legacyReadingCacheBaseDir: File? = if (cacheRootOverride == null) {
        context?.applicationContext?.filesDir?.let { File(it, "gallery-cache") }
    } else {
        null
    }

    private val downloadAudit = GalleryDownloadAudit(
        dispatchers = dispatchers,
        storage = storageRootManager,
        json = json,
        requireAndroidImageDecoder = requireAndroidImageDecoder,
        defaultLayout = ::downloadLayout,
        bookFolder = ::bookFolder,
        resolveReadingRoot = ::resolveReadingRoot,
        readDiskBook = ::readDiskBook,
        atomicWrite = ::atomicWriteBytes,
        mergeDownloadLinks = ::mergeDownloadLinks,
    )

    private val readingCache = GalleryReadingCacheStore(
        baseDir = readingCacheBaseDir,
        legacyBaseDir = legacyReadingCacheBaseDir,
        siteDir = ::readingCacheDir,
    )

    private val incognitoCache = GalleryIncognitoCache()
    private val thumbnailPermits = Semaphore(THUMBNAIL_CONCURRENCY)

    private val imageFetcher = GalleryImageFetcher(
        imageClient = imageClient,
        siteRegistryProvider = siteRegistryProvider,
        unscrambler = unscrambler,
        requireAndroidImageDecoder = requireAndroidImageDecoder,
        hostPacer = hostPacer,
        errorReporter = errorReporter,
    )

    private fun readingCacheDir(siteId: SiteId): File =
        File(readingCacheBaseDir, siteId.value).apply { mkdirs() }

    val downloadsAllowed: Boolean get() = storageRootManager.canWriteDownloads

    /**
     * Resolves a safe image-fetch concurrency (`2..3`, capped at `2` for strict-rate-limit sites).
     */
    fun recommendedImageConcurrency(
        siteId: SiteId,
        requested: Int = DEFAULT_IMAGE_CONCURRENCY,
    ): Int {
        val clamped = requested.coerceIn(1, MAX_IMAGE_CONCURRENCY)
        val descriptor = siteRegistryProvider().get(siteId)?.descriptor ?: return clamped
        val strictSite = descriptor.networkProfile.imageIntervalMs >= STRICT_IMAGE_INTERVAL_THRESHOLD_MS ||
            descriptor.networkProfile.pageIntervalMs >= STRICT_PAGE_INTERVAL_THRESHOLD_MS
        return if (strictSite) minOf(clamped, 2) else clamped
    }

    fun checkDownloadsAllowed() = storageRootManager.checkDownloadsAllowed()

    fun downloadLayout(): StorageLayout = storageRootManager.layout()

    fun bookFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File {
        require(mediaId.isNotBlank()) { "mediaId must not be blank" }
        val siteDir = File(layout.comicsDir, siteId.value)
        val bookDir = File(siteDir, StorageRootManager.sha256Hex(mediaId))
        check(
            StorageRootManager.directChild(layout.root, layout.comicsDir) &&
                StorageRootManager.directChild(layout.comicsDir, siteDir) &&
                StorageRootManager.directChild(siteDir, bookDir),
        ) { "下载目录超出允许范围" }
        return bookDir
    }

    fun resolveReadingRoot(siteId: SiteId, mediaId: String): String {
        if (siteId.isLocal) return localLibraryImporter.libraryRoot.absolutePath
        val active = storageRootManager.layout()
        val ordered = storageRootManager.readableLayouts().sortedBy { it.root.canonicalPath != active.root.canonicalPath }
        val found = ordered.mapNotNull { layout ->
            val folder = runCatching { bookFolder(siteId, mediaId, layout) }.getOrNull() ?: return@mapNotNull null
            readDiskBook(folder, expectedSiteId = siteId, expectedMediaId = mediaId)?.also {
                if (layout.location == com.raven.app.core.model.StorageLocation.SHARED) {
                    storageRootManager.noteSharedGallery("${siteId.value}/${folder.name}")
                }
            }?.let { layout to it }
        }
        val best = found.firstOrNull { it.second.hasCompleteManifest() }?.first
            ?: found.firstOrNull { it.second.hasSelectionManifest() }?.first
            ?: found.firstOrNull()?.first
            ?: active
        return best.root.absolutePath
    }

    /** Fast O(1) manifest & metadata offline check (avoids decoding every image on hot list paths). */
    fun isDownloaded(siteId: SiteId, mediaId: String, sourceRoot: String = ""): Boolean {
        if (siteId.isLocal) return localLibraryImporter.hasLocalComicManifest(mediaId)
        val layouts = if (sourceRoot.isBlank()) {
            storageRootManager.readableLayouts()
        } else {
            listOf(storageRootManager.resolveSourceLayout(sourceRoot))
        }
        return layouts.any { layout ->
            val folder = runCatching { bookFolder(siteId, mediaId, layout) }.getOrNull() ?: return@any false
            readDiskBook(folder, expectedSiteId = siteId, expectedMediaId = mediaId)?.hasCompleteManifest() == true
        }
    }

    /** Deep per-page integrity check validating every image payload on disk (for audit/repair). */
    fun isDownloadedDeep(siteId: SiteId, mediaId: String, sourceRoot: String = ""): Boolean {
        if (siteId.isLocal) return localLibraryImporter.isLocalComicComplete(mediaId)
        val layouts = if (sourceRoot.isBlank()) {
            storageRootManager.readableLayouts()
        } else {
            listOf(storageRootManager.resolveSourceLayout(sourceRoot))
        }
        return layouts.any { layout ->
            val folder = runCatching { bookFolder(siteId, mediaId, layout) }.getOrNull() ?: return@any false
            readDiskBook(folder, expectedSiteId = siteId, expectedMediaId = mediaId)?.isComplete() == true
        }
    }

    fun isCompleteBookDirectory(folder: File): Boolean =
        readDiskBook(folder)?.isComplete() == true

    // ---- Detail Loading ----

    suspend fun loadDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
    ): OfflineGallerySnapshot = withContext(dispatchers.io) {
        if (siteId.isLocal) {
            val bookId = LocalLibraryImporter.parseLocalBookId(url) ?: mediaId
            val book = localLibraryImporter.getBook(bookId)
                ?: error("本地文件不存在，请重新导入同一文件或目录")
            val item = localLibraryImporter.toMediaItem(book)
            val pages = book.files.indices.map { idx ->
                val pageNum = idx + 1
                GalleryPage(
                    index = pageNum,
                    pageUrl = "${LocalLibraryImporter.buildLocalUri(book.id)}/$pageNum",
                    imageUrl = File(localLibraryImporter.libraryRoot, "${book.id}/${book.files[idx]}").toURI().toString(),
                )
            }
            val detail = GalleryDetail(
                item = item,
                description = "本地导入 · ${book.files.size} 页",
                pageCount = book.files.size,
                pages = pages,
            )
            return@withContext OfflineGallerySnapshot(
                detail = detail,
                downloadedPages = (1..book.files.size).toList(),
                requestedPages = (1..book.files.size).toList(),
                sourceRoot = localLibraryImporter.libraryRoot.absolutePath,
                isComplete = true,
            )
        }

        val resolvedRoot = sourceRoot.ifBlank { resolveReadingRoot(siteId, mediaId) }
        val layout = storageRootManager.resolveSourceLayout(resolvedRoot)
        val folder = bookFolder(siteId, mediaId, layout)
        val diskBook = readDiskBook(folder, expectedSiteId = siteId, expectedMediaId = mediaId)

        if (offlineOnly) {
            check(diskBook != null) { "图集下载信息缺失，请重新下载" }
            val ctx = currentCoroutineContext()
            val audit = diskBook.audit { ctx.ensureActive() }
            check(audit.validPages.isNotEmpty()) { "没有可离线读取的完整图页，请在下载中心检查并修复" }
            val requested = if (diskBook.hasCompleteMarker && audit.isComplete) {
                audit.validPages
            } else {
                diskBook.selection.ifEmpty { (1..audit.totalPages).toList() }
            }
            return@withContext OfflineGallerySnapshot(
                detail = diskBook.detail,
                downloadedPages = audit.validPages,
                requestedPages = requested,
                sourceRoot = resolvedRoot,
                isComplete = diskBook.hasCompleteMarker && audit.isComplete,
            )
        }

        val plugin = siteRegistryProvider().require(siteId)
        val gallerySource = plugin.gallerySource
            ?: throw SiteException.Unsupported("站点 ${siteId.value} 不支持图集浏览", siteId = siteId)
        val allowSharedCache = gallerySource.allowsSharedDetailCache
        val incognito = isIncognito(siteId)
        val cacheFile = if (allowSharedCache && !incognito) {
            File(readingCacheDir(siteId), "${StorageRootManager.sha256Hex(url)}.gallery.json")
        } else null

        val detail = try {
            val fresh = gallerySource.loadGalleryDetail(url)
            if (allowSharedCache) {
                if (cacheFile == null || isIncognito(siteId)) {
                    incognitoCache.putDetail(siteId, url, fresh)
                } else {
                    runCatching {
                        val bytes = json.encodeToString(GalleryDetail.serializer(), fresh).toByteArray()
                        if (isIncognito(siteId)) {
                            incognitoCache.putDetail(siteId, url, fresh)
                        } else {
                            atomicWriteBytes(cacheFile, bytes)
                        }
                    }
                }
            }
            fresh
        } catch (ce: CancellationException) {
            throw ce
        } catch (auth: SiteException.AuthRequired) {
            throw auth
        } catch (error: Exception) {
            if (!allowSharedCache || error is SiteException.Cancelled || error is SiteException.Forbidden ||
                (error !is IOException && error !is SiteException)
            ) throw error
            diskBook?.detail ?: (if (incognito || isIncognito(siteId)) {
                incognitoCache.getDetail(siteId, url)
            } else {
                cacheFile?.let { readJsonFile(it, GalleryDetail.serializer(), MAX_BOOK_JSON_BYTES) }
            }) ?: throw error
        }
        val ctx = currentCoroutineContext()
        val audit = diskBook?.audit { ctx.ensureActive() }
        OfflineGallerySnapshot(
            detail = detail,
            downloadedPages = audit?.validPages.orEmpty(),
            requestedPages = diskBook?.selection.orEmpty(),
            sourceRoot = resolvedRoot,
            isComplete = diskBook?.hasCompleteMarker == true && audit?.isComplete == true,
        )
    }

    // ---- Page URL Cache & Self-Healing ----

    fun cachedPageUrl(siteId: SiteId, mediaId: String, galleryUrl: String, pageIndex: Int, sourceRoot: String = ""): String? {
        if (siteId.isLocal) {
            val id = LocalLibraryImporter.parseLocalBookId(galleryUrl) ?: mediaId
            return "${LocalLibraryImporter.buildLocalUri(id)}/$pageIndex"
        }
        val layout = storageRootManager.resolveSourceLayout(sourceRoot.ifBlank { resolveReadingRoot(siteId, mediaId) })
        val folder = runCatching { bookFolder(siteId, mediaId, layout) }.getOrNull()
        val fromDownload = folder?.let { readLinksMap(it)[pageIndex] }?.takeIf { it.isNotBlank() }
        if (fromDownload != null) return fromDownload
        if (isIncognito(siteId)) {
            return incognitoCache.getLink(siteId, galleryUrl, pageIndex)
        }
        val cacheLinksFile = File(readingCacheDir(siteId), "${StorageRootManager.sha256Hex(galleryUrl)}.links.json")
        return readJsonFile(cacheLinksFile, KnownPageLinks.serializer(), MAX_BOOK_JSON_BYTES)
            ?.links?.get(pageIndex)
            ?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    fun forgetCachedPageLink(siteId: SiteId, galleryUrl: String, pageIndex: Int, staleUrl: String) {
        if (siteId.isLocal || galleryUrl.isBlank()) return
        if (isIncognito(siteId)) {
            incognitoCache.forgetLink(siteId, galleryUrl, pageIndex, staleUrl)
            return
        }
        val file = File(readingCacheDir(siteId), "${StorageRootManager.sha256Hex(galleryUrl)}.links.json")
        val existing = readJsonFile(file, KnownPageLinks.serializer(), MAX_BOOK_JSON_BYTES)?.links.orEmpty()
        if (existing[pageIndex] == staleUrl) {
            runCatching {
                atomicWriteBytes(file, json.encodeToString(KnownPageLinks.serializer(), KnownPageLinks(existing - pageIndex)).toByteArray())
            }
        }
    }

    private val isLowRamDevice by lazy {
        context?.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
    }

    private val decodePixelBudget: Long
        get() {
            val configuration = context?.resources?.configuration
            return galleryDecodePixelBudget(
                isLowRamDevice = isLowRamDevice,
                densityDpi = configuration?.densityDpi ?: 0,
                smallestWidthDp = configuration?.smallestScreenWidthDp ?: 0,
            )
        }

    /** Resolves a page's image URL without downloading its image. */
    suspend fun resolveReaderPageLink(detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean): GalleryPage =
        withContext(dispatchers.io) {
            val gallerySource = siteRegistryProvider().require(detail.item.siteId).gallerySource
                ?: throw SiteException.Unsupported("图集不支持读取", siteId = detail.item.siteId)
            val page = detail.pages.firstOrNull { it.index == pageIndex }
            if (!preferOriginal && page != null && page.imageUrl.isNotBlank()) return@withContext page
            imageFetcher.resolveOnlineGalleryPage(
                detail = detail,
                pageIndex = pageIndex,
                hintPageUrl = page?.pageUrl,
                gallerySource = gallerySource,
                preferOriginal = preferOriginal,
                forceReload = false,
            )
        }

    suspend fun loadRenderedPage(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean = false,
        forceReload: Boolean = false,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
        preparedPage: GalleryPage? = null,
    ): RenderedGalleryPage = withContext(dispatchers.io) {
        val original = loadOriginalPage(
            detail = detail,
            pageIndex = pageIndex,
            preferOriginal = preferOriginal,
            forceReload = forceReload,
            offlineOnly = offlineOnly,
            sourceRoot = sourceRoot,
            preparedPage = preparedPage,
        )
        RenderedGalleryPage(
            page = original.page,
            bitmap = decodeSampledBitmap(original.bytes, decodePixelBudget),
            fromCache = original.fromCache,
        )
    }

    suspend fun loadOriginalPage(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean = false,
        forceReload: Boolean = false,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
        preparedPage: GalleryPage? = null,
    ): OriginalGalleryPage = withContext(dispatchers.io) {
        val item = detail.item
        if (item.siteId.isLocal) {
            val bookId = LocalLibraryImporter.parseLocalBookId(item.url) ?: item.id
            val file = localLibraryImporter.getPageFile(bookId, pageIndex)
            check(ImageStructureValidator.isValidImageFile(file, LocalLibraryImporter.MAX_SINGLE_IMAGE_BYTES, requireAndroidImageDecoder)) {
                "本地图片文件已损坏，请重新导入"
            }
            val bytes = readBytesBounded(file, LocalLibraryImporter.MAX_SINGLE_IMAGE_BYTES)
                ?: error("无法读取本地图片")
            return@withContext OriginalGalleryPage(
                page = GalleryPage(
                    index = pageIndex,
                    pageUrl = "${LocalLibraryImporter.buildLocalUri(bookId)}/$pageIndex",
                    imageUrl = file.toURI().toString(),
                ),
                bytes = bytes,
                fromCache = true,
            )
        }

        val resolvedRoot = sourceRoot.ifBlank { resolveReadingRoot(item.siteId, item.id) }
        val knownPageUrl = cachedPageUrl(item.siteId, item.id, item.url, pageIndex, resolvedRoot)
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl

        // 1. Check permanent downloaded book folder first (required in offlineOnly mode).
        if (!forceReload || offlineOnly) {
            val layout = storageRootManager.resolveSourceLayout(resolvedRoot)
            val bookDir = bookFolder(item.siteId, item.id, layout)
            val downloadUrl = readLinksMap(bookDir)[pageIndex] ?: knownPageUrl
            if (!downloadUrl.isNullOrBlank()) {
                val saved = readSavedPage(bookDir, downloadUrl, expectedIndex = pageIndex, json = json)
                if (saved != null) {
                    saved.readOriginal(requireAndroidImageDecoder)?.let { return@withContext it }
                    if (offlineOnly) {
                        error("下载图页已损坏，请在下载中心检查并修复")
                    }
                }
            }
        }
        check(!offlineOnly) { "下载图页缺失，请在下载中心重新下载；离线阅读不会连接网络" }

        // 2. Single-page self-heal: if a cached pageUrl fails resolution, forget it and re-resolve via detail once.
        val plugin = siteRegistryProvider().require(item.siteId)
        val gallerySource = plugin.gallerySource
            ?: throw SiteException.Unsupported("站点 ${item.siteId.value} 不支持图集读取", siteId = item.siteId)

        try {
            loadOnlinePageBytes(
                siteId = item.siteId,
                galleryUrl = item.url,
                detail = detail,
                pageIndex = pageIndex,
                hintPageUrl = knownPageUrl,
                gallerySource = gallerySource,
                imageUnscrambler = plugin.imageUnscrambler,
                preferOriginal = preferOriginal,
                forceReload = forceReload,
                preparedPage = preparedPage,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (limited: SiteException.RateLimited) {
            // The host asked us to wait. Refreshing the page link would immediately retry it.
            throw limited
        } catch (auth: SiteException.AuthRequired) {
            throw auth
        } catch (quota: SiteException.QuotaExceeded) {
            throw quota
        } catch (error: Exception) {
            if (!forceReload && (!knownPageUrl.isNullOrBlank() || preparedPage != null)) {
                knownPageUrl?.let { forgetCachedPageLink(item.siteId, item.url, pageIndex, it) }
                loadOnlinePageBytes(
                    siteId = item.siteId,
                    galleryUrl = item.url,
                    detail = detail,
                    pageIndex = pageIndex,
                    hintPageUrl = null,
                    gallerySource = gallerySource,
                    imageUnscrambler = plugin.imageUnscrambler,
                    preferOriginal = preferOriginal,
                    forceReload = true,
                )
            } else {
                throw error
            }
        }
    }

    /** Loads a scrub preview from the local library, downloads, or reading cache. */
    suspend fun loadCachedThumbnail(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean = false,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
    ): RenderedGalleryPage? = withContext(dispatchers.io) {
        if (targetSizePx <= 0) return@withContext null
        val item = detail.item
        val original = if (item.siteId.isLocal) {
            try {
                loadOriginalPage(detail, pageIndex, offlineOnly = true, sourceRoot = sourceRoot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        } else {
            val resolvedRoot = sourceRoot.ifBlank { resolveReadingRoot(item.siteId, item.id) }
            val knownPageUrl = cachedPageUrl(item.siteId, item.id, item.url, pageIndex, resolvedRoot)
                ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
            readThumbnailPage(item, resolvedRoot, knownPageUrl, pageIndex, preferOriginal, offlineOnly)
        } ?: return@withContext null
        val thumbnail = decodeThumbnailBitmap(original.bytes, targetSizePx, decodePixelBudget) ?: return@withContext null
        RenderedGalleryPage(original.page, thumbnail, original.fromCache)
    }

    suspend fun loadThumbnail(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean = false,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
    ): RenderedGalleryPage = withContext(dispatchers.io) {
        val item = detail.item
        if (item.siteId.isLocal || offlineOnly) {
            val original = loadOriginalPage(
                detail = detail,
                pageIndex = pageIndex,
                preferOriginal = preferOriginal,
                forceReload = false,
                offlineOnly = offlineOnly,
                sourceRoot = sourceRoot,
            )
            return@withContext original.renderThumbnail(targetSizePx)
        }

        val resolvedRoot = sourceRoot.ifBlank { resolveReadingRoot(item.siteId, item.id) }
        val knownPageUrl = cachedPageUrl(item.siteId, item.id, item.url, pageIndex, resolvedRoot)
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl

        readThumbnailPage(item, resolvedRoot, knownPageUrl, pageIndex, preferOriginal)?.let {
            return@withContext it.renderThumbnail(targetSizePx)
        }

        val original = fetchAndCacheThumbnailOriginal(
            detail = detail,
            pageIndex = pageIndex,
            resolvedRoot = resolvedRoot,
            knownPageUrl = knownPageUrl,
            preferOriginal = preferOriginal,
        )
        original.renderThumbnail(targetSizePx)
    }

    internal suspend fun fetchAndCacheThumbnailOriginal(
        detail: GalleryDetail,
        pageIndex: Int,
        resolvedRoot: String = resolveReadingRoot(detail.item.siteId, detail.item.id),
        knownPageUrl: String? = cachedPageUrl(detail.item.siteId, detail.item.id, detail.item.url, pageIndex, resolvedRoot)
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl,
        preferOriginal: Boolean = false,
    ): OriginalGalleryPage = thumbnailPermits.withPermit {
        val item = detail.item
        readThumbnailPage(item, resolvedRoot, knownPageUrl, pageIndex, preferOriginal)?.let {
            return@withPermit it
        }
        val plugin = siteRegistryProvider().require(item.siteId)
        val gallerySource = plugin.gallerySource
            ?: throw SiteException.Unsupported("站点 ${item.siteId.value} 不支持图集读取", siteId = item.siteId)
        val resolvedPage = try {
            imageFetcher.resolveOnlineGalleryPage(
                detail = detail,
                pageIndex = pageIndex,
                hintPageUrl = knownPageUrl,
                gallerySource = gallerySource,
                preferOriginal = preferOriginal,
                forceReload = false,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (limited: SiteException.RateLimited) {
            throw limited
        } catch (auth: SiteException.AuthRequired) {
            throw auth
        } catch (quota: SiteException.QuotaExceeded) {
            throw quota
        } catch (error: Exception) {
            if (!knownPageUrl.isNullOrBlank()) {
                forgetCachedPageLink(item.siteId, item.url, pageIndex, knownPageUrl)
                imageFetcher.resolveOnlineGalleryPage(
                    detail = detail,
                    pageIndex = pageIndex,
                    hintPageUrl = null,
                    gallerySource = gallerySource,
                    preferOriginal = preferOriginal,
                    forceReload = true,
                )
            } else {
                throw error
            }
        }

        val (fetchedPage, finalBytes) = imageFetcher.fetchAndUnscrambleWithReload(
            siteId = item.siteId,
            initialPage = resolvedPage,
            gallerySource = gallerySource,
            imageUnscrambler = plugin.imageUnscrambler,
            preferOriginal = preferOriginal,
            refererHint = detail.item.extra["imageReferer"],
        )
        val canonicalPageUrl = knownPageUrl ?: fetchedPage.pageUrl
        val normalizedPage = fetchedPage.copy(pageUrl = canonicalPageUrl)
        storeInReadingCache(item.siteId, item.url, normalizedPage, finalBytes, preferOriginal)
        OriginalGalleryPage(normalizedPage, finalBytes, fromCache = false)
    }

    private fun OriginalGalleryPage.renderThumbnail(targetSizePx: Int): RenderedGalleryPage = RenderedGalleryPage(
        page = page,
        bitmap = decodeThumbnailBitmap(bytes, targetSizePx, decodePixelBudget)
            ?: decodeSampledBitmap(bytes, decodePixelBudget),
        fromCache = fromCache,
    )

    private fun readThumbnailPage(
        item: MediaItem,
        resolvedRoot: String,
        knownPageUrl: String?,
        pageIndex: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean = false,
    ): OriginalGalleryPage? {
        if (knownPageUrl.isNullOrBlank()) return null
        val layout = storageRootManager.resolveSourceLayout(resolvedRoot)
        val incognito = isIncognito(item.siteId)
        val stored = readStoredThumbnailPage(
            bookDir = bookFolder(item.siteId, item.id, layout),
            cacheDir = if (offlineOnly || incognito) null else File(readingCacheBaseDir, item.siteId.value),
            knownPageUrl = knownPageUrl,
            pageIndex = pageIndex,
            json = json,
            preferOriginal = preferOriginal,
            requireAndroidDecoder = requireAndroidImageDecoder,
        )
        if (stored != null || offlineOnly || !incognito) return stored
        return incognitoCache.getPage(item.siteId, readingCacheKey(knownPageUrl, pageIndex, preferOriginal))
    }

    private suspend fun loadOnlinePageBytes(
        siteId: SiteId,
        galleryUrl: String,
        detail: GalleryDetail,
        pageIndex: Int,
        hintPageUrl: String?,
        gallerySource: GallerySource,
        imageUnscrambler: ImageUnscrambler,
        preferOriginal: Boolean,
        forceReload: Boolean,
        preparedPage: GalleryPage? = null,
    ): OriginalGalleryPage {
        val incognito = isIncognito(siteId)
        val cacheDir = if (incognito) null else readingCacheDir(siteId)
        val initialPageUrl = hintPageUrl
        if (!forceReload && !initialPageUrl.isNullOrBlank()) {
            if (incognito) {
                incognitoCache.getPage(siteId, readingCacheKey(initialPageUrl, pageIndex, preferOriginal))
                    ?.let { cached ->
                        incognitoCache.putLink(siteId, galleryUrl, cached.page)
                        return cached
                    }
            } else if (cacheDir != null) {
                val cached = readSavedPage(
                    folder = cacheDir,
                    pageUrl = initialPageUrl,
                    expectedIndex = pageIndex,
                    json = json,
                    preferOriginal = preferOriginal,
                )
                if (cached != null) {
                    cached.readOriginal(requireAndroidImageDecoder)?.let { original ->
                        cached.file.setLastModified(System.currentTimeMillis())
                        rememberCacheLink(siteId, galleryUrl, original.page)
                        return original
                    }
                }
            }
        }

        val previousPage = if (forceReload && !initialPageUrl.isNullOrBlank()) {
            if (incognito) {
                incognitoCache.getPage(siteId, readingCacheKey(initialPageUrl, pageIndex, preferOriginal))?.page
            } else {
                cacheDir?.let { readSavedPage(it, initialPageUrl, pageIndex, json, preferOriginal)?.page }
            }
        } else {
            null
        }
        val suppliedPage = preparedPage?.takeIf { !forceReload && it.index == pageIndex && it.imageUrl.isNotBlank() }
        val resolvedPage = suppliedPage ?: imageFetcher.resolveOnlineGalleryPage(
            detail = detail,
            pageIndex = pageIndex,
            hintPageUrl = initialPageUrl,
            gallerySource = gallerySource,
            preferOriginal = preferOriginal,
            forceReload = forceReload,
            previousPage = previousPage,
        )

        val (finalPage, finalBytes) = imageFetcher.fetchAndUnscrambleWithReload(
            siteId = siteId,
            initialPage = resolvedPage,
            gallerySource = gallerySource,
            imageUnscrambler = imageUnscrambler,
            preferOriginal = preferOriginal,
            refererHint = detail.item.extra["imageReferer"],
        )

        val canonicalPageUrl = initialPageUrl ?: finalPage.pageUrl
        val normalizedPage = finalPage.copy(pageUrl = canonicalPageUrl)
        storeInReadingCache(siteId, galleryUrl, normalizedPage, finalBytes, preferOriginal)
        return OriginalGalleryPage(normalizedPage, finalBytes, fromCache = false)
    }

    private fun storeInReadingCache(
        siteId: SiteId,
        galleryUrl: String,
        normalizedPage: GalleryPage,
        bytes: ByteArray,
        preferOriginal: Boolean,
    ) {
        val key = readingCacheKey(normalizedPage.pageUrl, normalizedPage.index, preferOriginal)
        if (isIncognito(siteId)) {
            incognitoCache.putPage(siteId, key, OriginalGalleryPage(normalizedPage, bytes, fromCache = true))
            incognitoCache.putLink(siteId, galleryUrl, normalizedPage)
            return
        }
        val cacheDir = readingCacheDir(siteId)
        runCatching {
            writeSavedPage(cacheDir, key, normalizedPage, bytes, json)
            rememberCacheLink(siteId, galleryUrl, normalizedPage)
            readingCache.trim()
        }
    }

    // ---- Permanent Download Operations (used by GalleryDownloadEngine) ----

    suspend fun prepareDownload(
        item: MediaItem,
        layout: StorageLayout = downloadLayout(),
    ): GalleryDetail = withContext(dispatchers.io) {
        val folder = bookFolder(item.siteId, item.id, layout)
        folder.listFiles().orEmpty().filter { it.name.endsWith(".part") }.forEach { it.delete() }
        val existing = readDiskBook(folder, expectedSiteId = item.siteId, expectedMediaId = item.id)?.detail
        val detail = existing ?: run {
            val plugin = siteRegistryProvider().require(item.siteId)
            val source = plugin.gallerySource
                ?: throw SiteException.Unsupported("站点 ${item.siteId.value} 不支持图集下载", siteId = item.siteId)
            source.loadGalleryDetail(item.url)
        }
        check(detail.pageCount in 1..MAX_PAGE_NUMBER) { "图集页数无效：${detail.pageCount}" }
        if (existing == null) {
            atomicWriteBytes(File(folder, "book.json"), json.encodeToString(GalleryDetail.serializer(), detail).toByteArray())
        }
        if (layout.location == com.raven.app.core.model.StorageLocation.SHARED) {
            storageRootManager.noteSharedGallery("${item.siteId.value}/${folder.name}")
        }
        detail
    }

    /**
     * Downloads and commits a single gallery page atomically without allocating a full decoded bitmap.
     */
    suspend fun downloadPage(
        detail: GalleryDetail,
        pageIndex: Int,
        layout: StorageLayout = downloadLayout(),
        preferOriginal: Boolean = false,
    ): Pair<GalleryPage, Long> = withContext(dispatchers.io) {
        val item = detail.item
        val siteId = item.siteId
        val folder = bookFolder(siteId, item.id, layout)
        val plugin = siteRegistryProvider().require(siteId)
        val gallerySource = plugin.gallerySource
            ?: throw SiteException.Unsupported("站点 ${siteId.value} 不支持图集下载", siteId = siteId)

        val existingLink = readLinksMap(folder)[pageIndex]
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
        if (!existingLink.isNullOrBlank()) {
            val saved = readSavedPage(folder, existingLink, expectedIndex = pageIndex, json = json)
            if (saved != null && saved.isValid(requireAndroidImageDecoder)) {
                rememberDownloadLink(folder, saved.page)
                return@withContext saved.page to saved.file.length()
            }
        }

        // Reuse already-cached reading copy if valid (without creating a site cache dir in incognito).
        val cacheDir = File(readingCacheBaseDir, siteId.value)
        val cachedPage = existingLink?.takeIf { !isIncognito(siteId) && cacheDir.isDirectory }?.let {
            readSavedPage(
                folder = cacheDir,
                pageUrl = it,
                expectedIndex = pageIndex,
                json = json,
                preferOriginal = preferOriginal,
            )
        }?.takeIf { it.isValid(requireAndroidImageDecoder) }
        val cachedBytes = cachedPage?.let { readBytesBounded(it.file, MAX_GALLERY_IMAGE_BYTES) }

        val (finalPage, bytes) = if (cachedPage != null && cachedBytes != null) {
            cachedPage.page to cachedBytes
        } else {
            val resolved = if (!existingLink.isNullOrBlank()) {
                val inline = detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }
                inline ?: gallerySource.resolvePageImage(existingLink, preferOriginal = preferOriginal, forceReload = false)
            } else {
                val loaded = gallerySource.loadGalleryPage(detail, pageIndex, forceReload = false)
                if (loaded.imageUrl.isBlank()) {
                    gallerySource.resolvePageImage(loaded.pageUrl, preferOriginal = preferOriginal, forceReload = false)
                } else {
                    loaded
                }
            }
            check(resolved.index == pageIndex) { "原站返回了错误的图页编号（期望 $pageIndex，实际 ${resolved.index}）" }
            imageFetcher.fetchAndUnscrambleWithReload(
                siteId = siteId,
                initialPage = resolved,
                gallerySource = gallerySource,
                imageUnscrambler = plugin.imageUnscrambler,
                preferOriginal = preferOriginal,
                refererHint = detail.item.extra["imageReferer"],
            )
        }

        val canonicalPageUrl = existingLink ?: finalPage.pageUrl
        val normalized = finalPage.copy(pageUrl = canonicalPageUrl)
        val key = pageFileKey(normalized.pageUrl, normalized.index)
        writeSavedPage(folder, key, normalized, bytes, json)
        rememberDownloadLink(folder, normalized)
        normalized to bytes.size.toLong()
    }

    suspend fun auditDownload(
        siteId: SiteId,
        mediaId: String,
        sourceRoot: String = "",
    ): GalleryAudit = downloadAudit.audit(siteId, mediaId, sourceRoot)

    suspend fun auditWriteTarget(
        siteId: SiteId,
        mediaId: String,
        layout: StorageLayout = downloadLayout(),
    ): GalleryAudit? = downloadAudit.auditWriteTarget(siteId, mediaId, layout)

    suspend fun commitDownload(
        siteId: SiteId,
        mediaId: String,
        layout: StorageLayout,
        requestedPages: Set<Int>,
    ): GalleryAudit = downloadAudit.commit(siteId, mediaId, layout, requestedPages)

    suspend fun removeDownload(
        siteId: SiteId,
        mediaId: String,
        sourceRoot: String = "",
        knownRoot: String = "",
    ) = downloadAudit.remove(siteId, mediaId, sourceRoot, knownRoot)

    suspend fun importOfflineBook(
        stagedFolder: File,
        siteId: SiteId,
        mediaId: String,
        kind: DownloadKind,
        layout: StorageLayout,
    ): DiskSidecarRecord = downloadAudit.importBook(stagedFolder, siteId, mediaId, kind, layout)

    fun inspectDiskBookForRecovery(
        siteId: SiteId,
        folder: File,
        sourceRoot: String,
        checkActive: () -> Unit = {},
    ): DiskSidecarRecord? = downloadAudit.inspectRecovery(siteId, folder, sourceRoot, checkActive)

    fun duplicateBookCandidates(shouldStop: () -> Boolean = { false }): List<DuplicateBookCandidate> =
        downloadAudit.duplicateCandidates(shouldStop)

    // ---- Cache Inspection & Clearing ----

    fun readingCacheStats(siteId: SiteId): Pair<Int, Long> = readingCache.stats(siteId)

    fun readingCacheBytes(): Long = readingCache.totalBytes()

    fun clearReadingCache(siteId: SiteId) = readingCache.clearSite(siteId)

    /** Clears all transient in-memory incognito gallery details, page links, and cached pages. */
    fun clearIncognitoCache() = incognitoCache.clear()

    fun clearAllReadingCaches() {
        incognitoCache.clear()
        readingCache.clearAll()
    }

    /** Uses persisted gallery-to-page links so cache eviction can be scoped to finished works. */
    fun clearFinishedReadingCaches(galleryUrls: Map<SiteId, Set<String>>, cutoffMs: Long) {
        for ((siteId, urls) in galleryUrls) {
            readingCache.clearBefore(siteId, cutoffMs) { dir -> finishedReadingCacheEntries(dir, urls, cutoffMs, json) }
        }
    }

    // ---- Disk Helpers ----

    private fun readDiskBook(folder: File, expectedSiteId: SiteId? = null, expectedMediaId: String? = null): DiskBook? =
        readBookDisk(folder, expectedSiteId, expectedMediaId, json, requireAndroidImageDecoder)

    private fun readLinksMap(folder: File): Map<Int, String> = readKnownLinks(folder, json)

    @Synchronized
    private fun rememberDownloadLink(folder: File, page: GalleryPage) = appendDownloadLink(folder, page, json)

    @Synchronized
    private fun mergeDownloadLinks(folder: File, added: Map<Int, String>) {
        val links = KnownPageLinks(readKnownLinks(folder, json) + added)
        atomicWriteBytes(File(folder, "links.json"), json.encodeToString(KnownPageLinks.serializer(), links).toByteArray())
    }

    @Synchronized
    private fun rememberCacheLink(siteId: SiteId, galleryUrl: String, page: GalleryPage) {
        if (galleryUrl.isBlank()) return
        appendCacheLink(File(readingCacheDir(siteId), "${StorageRootManager.sha256Hex(galleryUrl)}.links.json"), page, json)
    }

    private fun <T> readJsonFile(file: File, serializer: kotlinx.serialization.KSerializer<T>, maxBytes: Long): T? =
        Companion.readJsonFile(file, serializer, maxBytes, json)

    private fun atomicWriteBytes(target: File, bytes: ByteArray) = writeBytesAtomic(target, bytes)

    private fun readBytesBounded(file: File, maxBytes: Long): ByteArray? = readBoundedBytes(file, maxBytes)

    companion object {
        const val READING_CACHE_MAX_BYTES: Long = 256L * 1024L * 1024L
        const val MAX_GALLERY_IMAGE_BYTES: Long = ImageStructureValidator.DEFAULT_MAX_GALLERY_IMAGE_BYTES
        const val DEFAULT_IMAGE_CONCURRENCY: Int = 3
        const val MAX_IMAGE_CONCURRENCY: Int = 3
        const val THUMBNAIL_CONCURRENCY: Int = 3
        private const val STRICT_IMAGE_INTERVAL_THRESHOLD_MS: Long = 300L
        private const val STRICT_PAGE_INTERVAL_THRESHOLD_MS: Long = 1_000L
        internal const val MAX_PAGE_NUMBER: Int = 100_000
        internal const val MAX_BOOK_JSON_BYTES: Long = 16L * 1024L * 1024L

        const val RECOVERY_NOTE: String =
            "本文件夹是一份已下载的图集（漫画或写真），由 Raven（渡鸦）保存。\n\n" +
                "book.json  详情与页数\n" +
                "links.json 页码与图源的对应关系\n" +
                "*.image    原始图页（按页保存）\n" +
                "complete   整本下载完成标记\n\n" +
                "把整个文件夹放回 Raven/comics/<站点>/ 之下，应用重装后可自动识别恢复。"

        internal fun pageFileKey(pageUrl: String, pageIndex: Int): String =
            downloadPageFileKey(pageUrl, pageIndex)

        internal fun <T> readJsonFile(
            file: File,
            serializer: kotlinx.serialization.KSerializer<T>,
            maxBytes: Long,
            json: Json,
        ): T? = runCatching {
            val parent = file.parentFile ?: return null
            if (!file.isFile || file.length() !in 1L..maxBytes || !StorageRootManager.directChild(parent, file)) {
                return null
            }
            json.decodeFromString(serializer, file.readText())
        }.getOrNull()
    }
}
