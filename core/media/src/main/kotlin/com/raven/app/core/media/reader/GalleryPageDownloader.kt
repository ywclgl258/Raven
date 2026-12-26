package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_PAGE_NUMBER
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import com.raven.app.core.media.storage.noteSharedGallery

/** Prepares and saves permanent gallery downloads under the requested quality. */
internal class GalleryPageDownloader(
    private val imageFetcher: GalleryImageFetcher,
    private val cache: GalleryPageCache,
    private val storage: StorageRootManager,
    private val offline: GalleryOfflineBooks,
    private val registry: () -> SiteRegistry,
    private val requireAndroidImageDecoder: Boolean,
    private val json: Json,
) {
    fun resolveQuality(item: MediaItem, requested: GalleryDownloadQuality?): GalleryDownloadQuality? {
        if (registry().get(item.siteId)?.descriptor?.hasCapability(SiteCapability.ORIGINAL_IMAGES) != true) {
            require(requested == null) { "此站点不支持选择下载图页画质" }
            return null
        }
        var quality = requested
        var hasLegacyPages = false
        for (layout in storage.readableLayouts()) {
            val folder = offline.bookFolder(item.siteId, item.id, layout)
            val index = readPageIndex(folder, json)
            val savedQuality = GalleryDownloadQuality.fromValue(index.downloadQuality)
            quality = quality ?: savedQuality
            check(savedQuality == null || savedQuality == quality) { DOWNLOAD_QUALITY_CONFLICT }
            hasLegacyPages = hasLegacyPages || (savedQuality == null && hasSavedDownloadPages(folder, index))
        }
        check(quality == null || !hasLegacyPages) { DOWNLOAD_QUALITY_CONFLICT }
        return quality
    }

    suspend fun prepare(item: MediaItem, layout: StorageLayout, quality: GalleryDownloadQuality?): GalleryDetail {
        val folder = offline.bookFolder(item.siteId, item.id, layout)
        val existing = offline.readDiskBook(folder, expectedSiteId = item.siteId, expectedMediaId = item.id)
        val index = existing?.pageIndex ?: readPageIndex(folder, json)
        val savedQuality = GalleryDownloadQuality.fromValue(index.downloadQuality)
        check(savedQuality == quality || (savedQuality == null && !hasSavedDownloadPages(folder, index))) {
            DOWNLOAD_QUALITY_CONFLICT
        }
        folder.listFiles().orEmpty().filter { it.name.endsWith(".part") }.forEach { file ->
            if (!file.delete() && file.exists()) RavenLog.w("GalleryPageDownloader", "Unable to remove partial gallery file")
        }
        val detail = existing?.detail ?: gallerySource(item, registry().require(item.siteId).gallerySource).loadGalleryDetail(item.url)
        check(detail.pageCount in 1..MAX_PAGE_NUMBER) { "图集页数无效：${detail.pageCount}" }
        if (existing == null) {
            writeBytesAtomic(File(folder, "book.json"), json.encodeToString(GalleryDetail.serializer(), detail).toByteArray())
        }
        if (quality != null && savedQuality == null) writePageIndex(folder, index.copy(downloadQuality = quality.value), json)
        if (layout.location == StorageLocation.SHARED) storage.noteSharedGallery("${item.siteId.value}/${folder.name}")
        return detail
    }

    fun openLinkSession(folder: File): DownloadLinkSession = DownloadLinkSession(folder, json)

    suspend fun download(
        detail: GalleryDetail,
        pageIndex: Int,
        layout: StorageLayout,
        preferOriginal: Boolean,
        quality: GalleryDownloadQuality?,
        session: DownloadLinkSession? = null,
    ): Pair<GalleryPage, Long> {
        val item = detail.item
        val siteId = item.siteId
        val folder = offline.bookFolder(siteId, item.id, layout)
        val plugin = registry().require(siteId)
        val source = gallerySource(item, plugin.gallerySource)
        val savedQuality = session?.quality ?: readPageIndex(folder, json).downloadQuality
        check(quality == GalleryDownloadQuality.fromValue(savedQuality)) { DOWNLOAD_QUALITY_CONFLICT }
        val inline = detail.pages.firstOrNull { it.index == pageIndex }
        val indexedLink = if (session != null) session.link(pageIndex) else readPageIndex(folder, json).links[pageIndex]
        val existingLink = indexedLink ?: inline?.pageUrl
        if (!existingLink.isNullOrBlank()) {
            val saved = readDownloadedPage(folder, existingLink, pageIndex, json, quality)
            if (saved != null && saved.isValid(requireAndroidImageDecoder)) {
                if (session != null) session.remember(saved.page) else rememberLink(folder, saved.page)
                return saved.page to saved.file.length()
            }
        }

        val requireOriginal = quality == GalleryDownloadQuality.ORIGINAL
        val useOriginal = quality?.preferOriginal ?: preferOriginal
        // Reader preferences can fall back to standard bytes. Only legacy jobs reuse the reading cache.
        val cached = existingLink?.takeIf { quality == null && !cache.isPrivate(siteId) }?.let { link ->
            readSavedPage(File(cache.baseDir, siteId.value), link, pageIndex, json, useOriginal)
                ?.readOriginal(requireAndroidImageDecoder)
        }
        val staged = if (cached == null) stageGalleryPage(folder) else null
        try {
            val (finalPage, payload) = if (cached != null) {
                cached.page to GalleryImageResponse.Image(cached.bytes)
            } else {
                val resolved = inline?.takeIf { it.imageUrl.isNotBlank() && (!requireOriginal || !it.originalImageUrl.isNullOrBlank()) }
                    ?: imageFetcher.resolveOnlineGalleryPage(detail, pageIndex, existingLink, source, useOriginal, forceReload = false)
                imageFetcher.fetchWithReload(
                    siteId, resolved, source, useOriginal, item.extra["imageReferer"], requireOriginal, plugin.imageUnscrambler, staged,
                )
            }
            currentCoroutineContext().ensureActive()
            val normalized = if (existingLink == null || existingLink == finalPage.pageUrl) finalPage
                else finalPage.copy(pageUrl = existingLink)
            val key = downloadPageFileKey(normalized.pageUrl, normalized.index, quality)
            val size = when (payload) {
                is GalleryImageResponse.Image -> {
                    writeSavedPage(folder, key, normalized, payload.bytes, json)
                    payload.bytes.size.toLong()
                }
                is GalleryImageResponse.Staged -> {
                    publishSavedPage(folder, key, normalized, payload, json)
                    payload.length
                }
            }
            if (session != null) session.remember(normalized) else rememberLink(folder, normalized)
            return normalized to size
        } finally {
            if (staged != null && staged.exists() && !staged.delete() && staged.exists()) {
                RavenLog.w("GalleryPageDownloader", "Unable to remove staged gallery page")
            }
        }
    }

    @Synchronized
    fun mergeLinks(folder: File, added: Map<Int, String>) {
        val index = readPageIndex(folder, json)
        writePageIndex(folder, index.copy(links = index.links + added), json)
    }

    @Synchronized
    private fun rememberLink(folder: File, page: GalleryPage) = appendDownloadLink(folder, page, json)

    private fun hasSavedDownloadPages(folder: File, index: KnownPageLinks): Boolean =
        index.links.isNotEmpty() || folder.listFiles()?.any { it.name.endsWith(".image") } == true

    private fun gallerySource(item: MediaItem, source: GallerySource?): GallerySource =
        source ?: throw SiteException.Unsupported("站点 ${item.siteId.value} 不支持图集下载", siteId = item.siteId)
}
