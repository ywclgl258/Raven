package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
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
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpCall
import com.raven.app.core.network.RavenHttpClient

/** Entry point for reading, downloading, and recovering gallery pages. */
class GalleryPageRepository(
    private val context: Context?,
    imageClient: RavenHttpClient,
    private val storageRootManager: StorageRootManager,
    localLibraryImporter: LocalLibraryImporter,
    private val siteRegistryProvider: () -> SiteRegistry,
    unscrambler: JmcomicBitmapUnscrambler = JmcomicBitmapUnscrambler(),
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val options: GalleryPageOptions = GalleryPageOptions(),
    private val upscale: GalleryUpscaleSupport = GalleryUpscaleSupport(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val cacheBase = options.cacheRootOverride ?: File(
        checkNotNull(context?.applicationContext?.cacheDir) { "Context or cacheRootOverride required" }, "gallery-cache",
    )
    private val legacyCacheBase = if (options.cacheRootOverride == null) {
        context?.applicationContext?.filesDir?.let { File(it, "gallery-cache") }
    } else null
    internal val offline = GalleryOfflineBooks(storageRootManager, localLibraryImporter, json, options.requireAndroidImageDecoder)
    internal val cache = GalleryPageCache(
        cacheBase, legacyCacheBase, json, options.requireAndroidImageDecoder, options.isIncognito, ::siteKeepsReadingCache,
    )
    private val imageFetcher = GalleryImageFetcher(
        imageClient, siteRegistryProvider, unscrambler, options.requireAndroidImageDecoder, options.hostPacer, options.errorReporter,
    )
    private val details = GalleryDetailLoader(siteRegistryProvider, offline, cache)
    private val pages = GalleryPageLoader(siteRegistryProvider, offline, cache, imageFetcher)
    internal val downloads = GalleryPageDownloader(
        imageFetcher, cache, storageRootManager, offline, siteRegistryProvider, options.requireAndroidImageDecoder, json,
    )
    internal val downloadAudit = GalleryDownloadAudit(
        dispatchers, storageRootManager, json, options.requireAndroidImageDecoder, offline::bookFolder,
        offline::resolveReadingRoot, offline::readDiskBook, ::writeBytesAtomic, downloads::mergeLinks,
    )
    private val isLowRamDevice by lazy { context?.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false }
    private val aiUpscaler: NcnnImageUpscalerBridge? by lazy {
        upscale.upscaleModelManager?.let { NcnnImageUpscalerBridge(it, upscale.upscaleEngineInstaller) }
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
    /** Reads the per-site retention flag from the registry; absent or unknown sites keep the default. */
    private fun siteKeepsReadingCache(siteValue: String): Boolean = runCatching {
        siteRegistryProvider().record(SiteId.of(siteValue))?.gallerySource?.keepsReadingCacheForever == true
    }.getOrDefault(false)

    fun isCompleteBookDirectory(folder: File): Boolean = offline.readDiskBook(folder)?.isComplete() == true

    suspend fun loadDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
        sourceRoot: String = "",
        forceRefresh: Boolean = false,
    ): OfflineGallerySnapshot = withContext(dispatchers.io) {
        details.load(siteId, mediaId, url, offlineOnly, sourceRoot, forceRefresh)
    }

    suspend fun peekCachedDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
        sourceRoot: String = "",
    ): CachedGalleryDetailSnapshot? = withContext(dispatchers.io) {
        details.peekCached(siteId, mediaId, url, sourceRoot)
    }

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
        val budget = effectiveDecodePixelBudget(decodePixelBudget, maxDecodePixels)
        val maxSrPixels = if (upscaleMode.isEnabled) upscaleOutputPixelBudget(budget, upscaleMode, isLowRamDevice) else 0L
        val cacheKey = if (upscaleMode.isEnabled) {
            srCacheKey(detail, pageIndex, preferOriginal, upscaleMode)
        } else null
        if (forceReload && cacheKey != null) upscale.srCache?.remove(cacheKey)
        val page = if (cacheKey != null) preparedPage ?: detail.pages.firstOrNull { it.index == pageIndex } else null
        if (!forceReload && cacheKey != null && page != null) {
            upscale.srCache?.get(cacheKey, memoryOnly = !allowAi, maxPixels = maxSrPixels)?.let {
                return@withContext RenderedGalleryPage(page, it, true, aiEnhanced = true)
            }
        }
        val original = pages.loadOriginal(detail, pageIndex, preferOriginal, forceReload, offlineOnly, sourceRoot, preparedPage)
        val decoded = decodeSampledBitmap(original.bytes, budget)
        val ai = if (allowAi && upscaleMode.isEnabled) enhance(decoded, upscaleMode, budget, cacheKey, interactive = false) else null
        if (ai != null) decoded.recycle()
        RenderedGalleryPage(
            page = original.page,
            bitmap = ai ?: decoded,
            fromCache = original.fromCache,
            aiEnhanced = ai != null,
            fellBackFromOriginal = original.fellBackFromOriginal,
        )
    }

    /** The reader owns the visible bitmap. Never recycle it or download the same page again. */
    suspend fun enhancePreview(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
        preview: Bitmap,
        mode: ImageUpscaleMode,
        maxDecodePixels: Long,
    ): Bitmap? = withContext(dispatchers.io) {
        if (!mode.isEnabled || !aiUpscaleInstalled(mode)) return@withContext null
        val budget = effectiveDecodePixelBudget(decodePixelBudget, maxDecodePixels)
        val maxSrPixels = upscaleOutputPixelBudget(budget, mode, isLowRamDevice)
        val key = srCacheKey(detail, pageIndex, preferOriginal, mode)
        val cached = key?.let { upscale.srCache?.get(it, maxPixels = maxSrPixels) }
        cached ?: enhance(preview, mode, budget, key, interactive = true)
    }

    private suspend fun enhance(
        source: Bitmap, mode: ImageUpscaleMode, budget: Long, key: String?, interactive: Boolean,
    ): Bitmap? {
        val maxOut = upscaleOutputPixelBudget(budget, mode, isLowRamDevice)
        val result = withContext(dispatchers.default) { aiUpscaler?.upscale(source, mode, maxOut) }
        if (result != null && key != null) upscale.srCache?.put(key, result, interactive)
        return result
    }

    private fun srCacheKey(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
        mode: ImageUpscaleMode,
    ): String? {
        if (options.isIncognito(detail.item.siteId)) return null
        val entry = upscale.upscaleModelManager?.readyModel(mode.factor)?.entry ?: return null
        return upscale.srCache?.key(
            siteId = detail.item.siteId.value,
            mediaId = detail.item.id,
            pageIndex = pageIndex,
            preferOriginal = preferOriginal,
            modelId = entry.id,
            scale = entry.scale,
        )
    }

    internal fun aiUpscaleInstalled(mode: ImageUpscaleMode = ImageUpscaleMode.X2): Boolean =
        mode.isEnabled && upscale.upscaleEngineInstaller?.installedPath() != null &&
            upscale.upscaleModelManager?.readyModel(mode.factor) != null

    fun aiUpscaleReady(mode: ImageUpscaleMode): Boolean = aiUpscaleInstalled(mode) && aiUpscaler?.isReady() == true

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
