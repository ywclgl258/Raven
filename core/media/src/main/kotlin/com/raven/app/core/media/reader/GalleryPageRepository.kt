package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.DuplicateBookCandidate
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/** Entry point for reading, downloading, and recovering gallery pages. */
class GalleryPageRepository(
    private val context: Context?,
    imageClient: OkHttpClient,
    private val storageRootManager: StorageRootManager,
    localLibraryImporter: LocalLibraryImporter,
    private val siteRegistryProvider: () -> SiteRegistry,
    unscrambler: JmcomicBitmapUnscrambler = JmcomicBitmapUnscrambler(),
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    cacheRootOverride: File? = null,
    requireAndroidImageDecoder: Boolean = true,
    hostPacer: HostPacer? = null,
    errorReporter: SiteErrorReporter? = null,
    isIncognito: (SiteId?) -> Boolean = { false },
    private val imageUpscaler: ImageUpscaler = NativeImageUpscalerBridge,
    private val upscaleModelManager: UpscaleModelManager? = null,
    private val srCache: SrBitmapCache? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val cacheBase = cacheRootOverride ?: File(
        checkNotNull(context?.applicationContext?.cacheDir) { "Context or cacheRootOverride required" }, "gallery-cache",
    )
    private val legacyCacheBase = if (cacheRootOverride == null) {
        context?.applicationContext?.filesDir?.let { File(it, "gallery-cache") }
    } else null
    internal val offline = GalleryOfflineBooks(storageRootManager, localLibraryImporter, json, requireAndroidImageDecoder)
    private val cache = GalleryPageCache(cacheBase, legacyCacheBase, json, requireAndroidImageDecoder, isIncognito)
    private val imageFetcher = GalleryImageFetcher(
        imageClient, siteRegistryProvider, unscrambler, requireAndroidImageDecoder, hostPacer, errorReporter,
    )
    private val details = GalleryDetailLoader(siteRegistryProvider, offline, cache)
    private val pages = GalleryPageLoader(siteRegistryProvider, offline, cache, imageFetcher)
    internal val downloads = GalleryPageDownloader(
        imageFetcher, cache, storageRootManager, offline, siteRegistryProvider, requireAndroidImageDecoder, json,
    )
    private val downloadAudit = GalleryDownloadAudit(
        dispatchers, storageRootManager, json, requireAndroidImageDecoder, offline::bookFolder,
        offline::resolveReadingRoot, offline::readDiskBook, ::writeBytesAtomic, downloads::mergeLinks,
    )
    private val isLowRamDevice by lazy { context?.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false }
    private val aiUpscaler: NcnnImageUpscalerBridge? by lazy {
        upscaleModelManager?.let(::NcnnImageUpscalerBridge)
    }
    private val decodePixelBudget: Long
        get() {
            val config = context?.resources?.configuration
            return galleryDecodePixelBudget(isLowRamDevice, config?.densityDpi ?: 0, config?.smallestScreenWidthDp ?: 0)
        }

    val downloadsAllowed: Boolean get() = storageRootManager.canWriteDownloads
    fun checkDownloadsAllowed() = storageRootManager.checkDownloadsAllowed()
    fun downloadLayout(): StorageLayout = storageRootManager.layout()

    fun recommendedImageConcurrency(siteId: SiteId, requested: Int = DEFAULT_IMAGE_CONCURRENCY): Int {
        val clamped = requested.coerceIn(1, MAX_IMAGE_CONCURRENCY)
        val profile = siteRegistryProvider().get(siteId)?.descriptor?.networkProfile ?: return clamped
        val strict = profile.imageIntervalMs >= STRICT_IMAGE_INTERVAL_THRESHOLD_MS || profile.pageIntervalMs >= STRICT_PAGE_INTERVAL_THRESHOLD_MS
        return if (strict) minOf(clamped, 2) else clamped
    }

    fun bookFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File = offline.bookFolder(siteId, mediaId, layout)
    fun resolveReadingRoot(siteId: SiteId, mediaId: String): String = offline.resolveReadingRoot(siteId, mediaId)
    fun isDownloaded(siteId: SiteId, mediaId: String, sourceRoot: String = "", quality: GalleryDownloadQuality? = null): Boolean =
        offline.isDownloaded(siteId, mediaId, sourceRoot, quality)
    fun isDownloadedDeep(siteId: SiteId, mediaId: String, sourceRoot: String = ""): Boolean =
        offline.isDownloadedDeep(siteId, mediaId, sourceRoot)
    fun isCompleteBookDirectory(folder: File): Boolean = offline.readDiskBook(folder)?.isComplete() == true

    suspend fun loadDetail(
        siteId: SiteId, mediaId: String, url: String, offlineOnly: Boolean = false, sourceRoot: String = "",
    ): OfflineGallerySnapshot = withContext(dispatchers.io) { details.load(siteId, mediaId, url, offlineOnly, sourceRoot) }

    fun cachedPageUrl(siteId: SiteId, mediaId: String, galleryUrl: String, pageIndex: Int, sourceRoot: String = ""): String? =
        pages.cachedPageUrl(siteId, mediaId, galleryUrl, pageIndex, sourceRoot)

    fun forgetCachedPageLink(siteId: SiteId, galleryUrl: String, pageIndex: Int, staleUrl: String) =
        cache.forgetLink(siteId, galleryUrl, pageIndex, staleUrl)

    suspend fun resolveReaderPageLink(detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean): GalleryPage =
        withContext(dispatchers.io) { pages.resolveReaderPageLink(detail, pageIndex, preferOriginal) }

    suspend fun loadRenderedPage(
        detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean = false,
        forceReload: Boolean = false, offlineOnly: Boolean = false,
        sourceRoot: String = "", preparedPage: GalleryPage? = null,
        upscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF,
        maxDecodePixels: Long? = null,
        allowAi: Boolean = true,
    ): RenderedGalleryPage = withContext(dispatchers.io) {
        val cacheKey = if (upscaleMode == ImageUpscaleMode.X2) srCacheKey(detail, pageIndex, preferOriginal) else null
        if (cacheKey != null) {
            srCache?.get(cacheKey)?.let { cached ->
                val page = detail.pages.firstOrNull { it.index == pageIndex } ?: preparedPage
                if (page != null) {
                    return@withContext RenderedGalleryPage(
                        page = page,
                        bitmap = cached,
                        fromCache = true,
                        aiEnhanced = true,
                    )
                }
            }
        }
        val original = pages.loadOriginal(detail, pageIndex, preferOriginal, forceReload, offlineOnly, sourceRoot, preparedPage)
        val budget = effectiveDecodePixelBudget(decodePixelBudget, maxDecodePixels)
        val decoded = decodeSampledBitmap(original.bytes, budget)
        var aiEnhanced = false
        val finalBitmap = if (upscaleMode.isEnabled) {
            withContext(dispatchers.default) {
                val maxOut = upscaleOutputPixelBudget(budget, upscaleMode, isLowRamDevice)
                val ai = if (allowAi) aiUpscaler?.upscale(decoded, upscaleMode, maxOut) else null
                aiEnhanced = ai != null
                if (ai != null && cacheKey != null) srCache?.put(cacheKey, ai)
                val upscaled = ai ?: imageUpscaler.upscale(decoded, upscaleMode, maxOut)
                if (upscaled !== decoded && !decoded.isRecycled) decoded.recycle()
                upscaled
            }
        } else decoded
        RenderedGalleryPage(original.page, finalBitmap, original.fromCache, aiEnhanced = aiEnhanced)
    }

    private fun srCacheKey(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
    ): String? {
        val entry = upscaleModelManager?.model ?: return null
        if (!aiUpscaleReady(ImageUpscaleMode.X2)) return null
        return srCache?.key(
            siteId = detail.item.siteId.value,
            mediaId = detail.item.id,
            pageIndex = pageIndex,
            preferOriginal = preferOriginal,
            modelId = entry.id,
            scale = entry.scale,
        )
    }

    fun aiUpscaleReady(mode: ImageUpscaleMode): Boolean =
        mode == ImageUpscaleMode.X2 && aiUpscaler?.isAvailable == true &&
            upscaleModelManager?.readyModel() != null

    fun cancelAiEnhancement() {
        aiUpscaler?.cancelActive()
    }

    suspend fun loadOriginalPage(
        detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean = false,
        forceReload: Boolean = false, offlineOnly: Boolean = false,
        sourceRoot: String = "", preparedPage: GalleryPage? = null,
    ): OriginalGalleryPage = withContext(dispatchers.io) {
        pages.loadOriginal(detail, pageIndex, preferOriginal, forceReload, offlineOnly, sourceRoot, preparedPage)
    }

    /** Returns a scrub preview without doing network I/O. */
    suspend fun loadCachedThumbnail(
        detail: GalleryDetail, pageIndex: Int, targetSizePx: Int, preferOriginal: Boolean = false,
        offlineOnly: Boolean = false, sourceRoot: String = "",
    ): RenderedGalleryPage? = withContext(dispatchers.io) {
        if (targetSizePx <= 0) return@withContext null
        val original = pages.readCachedOriginal(detail, pageIndex, preferOriginal, offlineOnly, sourceRoot) ?: return@withContext null
        val bitmap = decodeThumbnailBitmap(original.bytes, targetSizePx, decodePixelBudget)
        if (bitmap == null) RavenLog.w("GalleryPageRepository", "Unable to decode cached gallery thumbnail")
        bitmap?.let { RenderedGalleryPage(original.page, it, original.fromCache) }
    }

    suspend fun loadThumbnail(
        detail: GalleryDetail, pageIndex: Int, targetSizePx: Int, preferOriginal: Boolean = false,
        offlineOnly: Boolean = false, sourceRoot: String = "",
    ): RenderedGalleryPage = withContext(dispatchers.io) {
        val item = detail.item
        val original = if (item.siteId.isLocal || offlineOnly) {
            pages.loadOriginal(detail, pageIndex, preferOriginal, false, offlineOnly, sourceRoot, null)
        } else {
            val root = sourceRoot.ifBlank { resolveReadingRoot(item.siteId, item.id) }
            val link = cachedPageUrl(item.siteId, item.id, item.url, pageIndex, root)
                ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
            pages.readThumbnailPage(item, root, link, pageIndex, preferOriginal)
                ?: fetchAndCacheThumbnailOriginal(detail, pageIndex, root, link, preferOriginal)
        }
        val budget = decodePixelBudget
        val bitmap = decodeThumbnailBitmap(original.bytes, targetSizePx, budget) ?: decodeSampledBitmap(original.bytes, budget)
        RenderedGalleryPage(original.page, bitmap, original.fromCache)
    }

    internal suspend fun fetchAndCacheThumbnailOriginal(
        detail: GalleryDetail,
        pageIndex: Int,
        resolvedRoot: String = resolveReadingRoot(detail.item.siteId, detail.item.id),
        knownPageUrl: String? = cachedPageUrl(detail.item.siteId, detail.item.id, detail.item.url, pageIndex, resolvedRoot)
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl,
        preferOriginal: Boolean = false,
    ): OriginalGalleryPage = pages.fetchForThumbnail(detail, pageIndex, resolvedRoot, knownPageUrl, preferOriginal)

    internal fun resolveNewDownloadQuality(item: MediaItem, requested: GalleryDownloadQuality?): GalleryDownloadQuality? =
        downloads.resolveQuality(item, requested)

    suspend fun prepareDownload(
        item: MediaItem, layout: StorageLayout = downloadLayout(), quality: GalleryDownloadQuality? = null,
    ): GalleryDetail = withContext(dispatchers.io) { downloads.prepare(item, layout, quality) }

    suspend fun downloadPage(
        detail: GalleryDetail, pageIndex: Int, layout: StorageLayout = downloadLayout(),
        preferOriginal: Boolean = false, quality: GalleryDownloadQuality? = null,
    ): Pair<GalleryPage, Long> = withContext(dispatchers.io) { downloads.download(detail, pageIndex, layout, preferOriginal, quality) }

    suspend fun auditDownload(siteId: SiteId, mediaId: String, sourceRoot: String = ""): GalleryAudit =
        downloadAudit.audit(siteId, mediaId, sourceRoot)

    suspend fun auditWriteTarget(
        siteId: SiteId, mediaId: String, layout: StorageLayout = downloadLayout(), quality: GalleryDownloadQuality? = null,
    ): GalleryAudit? = downloadAudit.auditWriteTarget(siteId, mediaId, layout, quality)

    suspend fun commitDownload(
        siteId: SiteId, mediaId: String, layout: StorageLayout, requestedPages: Set<Int>, quality: GalleryDownloadQuality? = null,
    ): GalleryAudit = downloadAudit.commit(siteId, mediaId, layout, requestedPages, quality)

    suspend fun removeDownload(siteId: SiteId, mediaId: String, sourceRoot: String = "", knownRoot: String = "") =
        downloadAudit.remove(siteId, mediaId, sourceRoot, knownRoot)

    suspend fun importOfflineBook(
        stagedFolder: File, siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout,
    ): DiskSidecarRecord = downloadAudit.importBook(stagedFolder, siteId, mediaId, kind, layout)

    fun inspectDiskBookForRecovery(
        siteId: SiteId, folder: File, sourceRoot: String, checkActive: () -> Unit = {},
    ): DiskSidecarRecord? = downloadAudit.inspectRecovery(siteId, folder, sourceRoot, checkActive)

    fun duplicateBookCandidates(shouldStop: () -> Boolean = { false }): List<DuplicateBookCandidate> =
        downloadAudit.duplicateCandidates(shouldStop)

    fun readingCacheStats(siteId: SiteId): Pair<Int, Long> = cache.stats(siteId)
    fun readingCacheBytes(): Long = cache.totalBytes()
    fun clearReadingCache(siteId: SiteId) = cache.clearSite(siteId)
    fun clearIncognitoCache() = cache.clearIncognito()
    fun clearAllReadingCaches() = cache.clearAll()
    fun clearFinishedReadingCaches(galleryUrls: Map<SiteId, Set<String>>, cutoffMs: Long) = cache.clearFinished(galleryUrls, cutoffMs)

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

        internal fun pageFileKey(pageUrl: String, pageIndex: Int, quality: GalleryDownloadQuality? = null): String =
            downloadPageFileKey(pageUrl, pageIndex, quality)

        internal fun <T> readJsonFile(file: File, serializer: KSerializer<T>, maxBytes: Long, json: Json): T? =
            readGalleryJson(file, serializer, maxBytes, json)
    }
}
