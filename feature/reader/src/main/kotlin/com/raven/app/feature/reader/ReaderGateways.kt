package com.raven.app.feature.reader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.raven.app.core.media.reader.CachedGalleryDetailSnapshot
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.reader.SafSaveOutcome
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SiteRegistry

/**
 * Decoded page payload held inside [com.raven.app.core.media.reader.ReaderBuffer].
 * Carries explicit [pixelWidth], [pixelHeight], and [byteSize] metadata so aspect ratio
 * preservation and 24 MiB offscreen budget accounting work identically on Android and pure JVM tests.
 */
data class LoadedReaderPage(
    val page: GalleryPage,
    val bitmap: Bitmap?,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val byteSize: Long,
    val fromCache: Boolean,
    val aiEnhanced: Boolean = false,
    val fellBackFromOriginal: Boolean = false,
) {
    val aspectRatio: Float?
        get() = if (pixelWidth > 0 && pixelHeight > 0) {
            pixelWidth.toFloat() / pixelHeight.toFloat()
        } else {
            val w = page.width
            val h = page.height
            if (w != null && h != null && w > 0 && h > 0) w.toFloat() / h.toFloat() else null
        }
}

/**
 * Abstraction over [com.raven.app.core.media.reader.GalleryPageRepository] for detail,
 * rendered-page, thumbnail, and original-byte loading.
 */
interface ReaderPageLoader {
    suspend fun loadDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
        forceRefresh: Boolean = false,
    ): OfflineGallerySnapshot

    suspend fun peekCachedDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
    ): CachedGalleryDetailSnapshot? = null

    suspend fun loadRenderedPage(
        detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean, forceReload: Boolean,
        offlineOnly: Boolean, sourceRoot: String, preparedPage: GalleryPage? = null,
        upscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF,
        maxDecodePixels: Long? = null,
        allowAi: Boolean = true,
    ): LoadedReaderPage

    suspend fun enhancePreview(
        detail: GalleryDetail, preview: LoadedReaderPage, preferOriginal: Boolean,
        mode: ImageUpscaleMode, maxDecodePixels: Long,
    ): LoadedReaderPage? = null

    suspend fun resolvePageLink(detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean): GalleryPage?

    suspend fun loadOriginalBytes(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): ByteArray

    suspend fun loadThumbnailBitmap(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): Bitmap?

    /**
     * Disk-only thumbnail variant used by the scrubber preview capsule: returns `null` instead of
     * resolving the page online when it is not downloaded, reading-cached, or local.
     */
    suspend fun loadCachedThumbnailBitmap(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): Bitmap?
}

/** Loads a serial comic's chapters in the source's official first-to-latest order. */
fun interface SerialChapterLoader {

    suspend fun loadChapters(siteId: SiteId, detail: GalleryDetail): List<MediaItem>
}

internal object SerialChapterListCache {
    private data class Key(val feedIdentity: Int, val siteId: SiteId, val comicId: String)

    private val entries = LruCache<Key, List<MediaItem>>(maxEntries = 32, ttlMs = 10L * 60L * 1_000L)

    suspend fun load(
        feed: FeedSource,
        siteId: SiteId,
        comicId: String,
        forceRefresh: Boolean = false,
    ): List<MediaItem> {
        val key = Key(System.identityHashCode(feed), siteId, comicId)
        if (forceRefresh) entries.remove(key)
        return entries.getOrPutSuspend(key) {
            feed.loadFeed(FeedRequest(siteId = siteId, section = "chapters", category = comicId, page = 1)).items
        }
    }
}

internal class SiteRegistrySerialChapterLoader(
    private val siteRegistry: SiteRegistry,
) : SerialChapterLoader {
    override suspend fun loadChapters(siteId: SiteId, detail: GalleryDetail): List<MediaItem> {
        if (detail.item.kind != MediaKind.SERIAL_COMIC && detail.chaptersUrl.isNullOrBlank()) return emptyList()
        val feed = siteRegistry.get(siteId)?.feedSource ?: return emptyList()
        val comicId = detail.item.extra["comicId"]?.takeIf { it.isNotBlank() }
            ?: detail.item.id.substringBefore(':')
        if (comicId.isBlank()) return emptyList()
        return SerialChapterListCache.load(feed, siteId, comicId)
    }
}

/**
 * Abstraction over [com.raven.app.core.media.reader.GalleryExporter] for preparing exports and
 * committing SAF outputs.
 */
interface GalleryExportGateway {
    suspend fun prepare(
        title: String,
        pages: List<Int>,
        mode: ExportMode,
        loadPageBytes: suspend (pageIndex: Int) -> ByteArray,
        onProgress: (String) -> Unit = {},
    ): PreparedExport

    suspend fun saveToSaf(
        prepared: PreparedExport,
        targetUri: Uri,
        isTree: Boolean,
        contentResolver: ContentResolver,
        onProgress: (String) -> Unit = {},
    ): SafSaveOutcome

    fun prepareShareUris(
        context: Context,
        authority: String,
        prepared: PreparedExport,
    ): List<Uri>

    fun removeStagingFolder(folder: java.io.File)
}

internal fun GalleryExportGateway.discard(prepared: PreparedExport) {
    readerResult { removeStagingFolder(prepared.folder) }
        .onFailure { com.raven.app.core.common.log.RavenLog.w("GalleryExport", "Unable to remove staging (${it.javaClass.simpleName})") }
}
