package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.SiteId

/**
 * Production [ReaderPageLoader] backed directly by [GalleryPageRepository].
 */
class RepositoryReaderPageLoader(
    private val repository: GalleryPageRepository,
) : ReaderPageLoader {
    override suspend fun loadDetail(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        forceRefresh: Boolean,
    ): OfflineGallerySnapshot = repository.loadDetail(
        siteId = siteId,
        mediaId = mediaId,
        url = url,
        offlineOnly = offlineOnly,
        forceRefresh = forceRefresh,
    )

    override suspend fun loadRenderedPage(
        detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean, forceReload: Boolean,
        offlineOnly: Boolean, sourceRoot: String, preparedPage: GalleryPage?, upscaleMode: ImageUpscaleMode,
        maxDecodePixels: Long?, allowAi: Boolean,
    ): LoadedReaderPage {
        val rendered = repository.loadRenderedPage(
            detail = detail, pageIndex = pageIndex, preferOriginal = preferOriginal,
            forceReload = forceReload, offlineOnly = offlineOnly, sourceRoot = sourceRoot,
            preparedPage = preparedPage, upscaleMode = upscaleMode, maxDecodePixels = maxDecodePixels,
            allowAi = allowAi,
        )
        val bmp = rendered.bitmap
        val bytes = maxOf(bmp.allocationByteCount.toLong(), bmp.byteCount.toLong())
        return LoadedReaderPage(
            page = rendered.page,
            bitmap = bmp,
            pixelWidth = bmp.width,
            pixelHeight = bmp.height,
            byteSize = bytes,
            fromCache = rendered.fromCache,
            aiEnhanced = rendered.aiEnhanced,
        )
    }

    override fun aiUpscaleReady(mode: ImageUpscaleMode): Boolean = repository.aiUpscaleReady(mode)

    override fun cancelAiEnhancement() {
        repository.cancelAiEnhancement()
    }

    override suspend fun resolvePageLink(detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean): GalleryPage =
        repository.resolveReaderPageLink(detail, pageIndex, preferOriginal)

    override suspend fun loadOriginalBytes(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): ByteArray = repository.loadOriginalPage(
        detail = detail,
        pageIndex = pageIndex,
        preferOriginal = preferOriginal,
        forceReload = false,
        offlineOnly = offlineOnly,
        sourceRoot = sourceRoot,
    ).bytes

    override suspend fun loadThumbnailBitmap(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): Bitmap? = repository.loadThumbnail(
        detail = detail,
        pageIndex = pageIndex,
        targetSizePx = targetSizePx,
        preferOriginal = preferOriginal,
        offlineOnly = offlineOnly,
        sourceRoot = sourceRoot,
    ).bitmap

    override suspend fun loadCachedThumbnailBitmap(
        detail: GalleryDetail,
        pageIndex: Int,
        targetSizePx: Int,
        preferOriginal: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
    ): Bitmap? = repository.loadCachedThumbnail(
        detail = detail,
        pageIndex = pageIndex,
        targetSizePx = targetSizePx,
        preferOriginal = preferOriginal,
        offlineOnly = offlineOnly,
        sourceRoot = sourceRoot,
    )?.bitmap
}
