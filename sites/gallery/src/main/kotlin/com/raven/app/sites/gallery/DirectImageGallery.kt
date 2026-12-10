package com.raven.app.sites.gallery

import com.raven.app.core.model.GalleryPage

/**
 * Shared stateless page addressing for single-request direct-image galleries.
 *
 * Each page URL is `<canonical>#img-<1-based index>`, so the reader/downloader can
 * re-resolve a page after process restart without persisting a page table.
 */
internal object DirectImageGallery {
    private const val FRAGMENT_PREFIX = "img-"

    fun pageUrl(canonicalUrl: String, pageIndex: Int): String =
        "$canonicalUrl#$FRAGMENT_PREFIX$pageIndex"

    fun decodePageUrl(pageUrl: String): Pair<String, Int>? {
        val hash = pageUrl.lastIndexOf('#')
        if (hash <= 0) return null
        val fragment = pageUrl.substring(hash + 1)
        if (!fragment.startsWith(FRAGMENT_PREFIX)) return null
        val pageIndex = fragment.removePrefix(FRAGMENT_PREFIX).toIntOrNull()?.takeIf { it > 0 } ?: return null
        return pageUrl.substring(0, hash) to pageIndex
    }

    fun pages(
        canonicalUrl: String,
        images: List<String>,
        thumbs: List<String?> = emptyList(),
        originals: List<String?> = emptyList(),
    ): List<GalleryPage> = images.mapIndexed { offset, imageUrl ->
        GalleryPage(
            index = offset + 1,
            pageUrl = pageUrl(canonicalUrl, offset + 1),
            imageUrl = imageUrl,
            originalImageUrl = originals.getOrNull(offset)?.takeIf { it.isNotBlank() && it != imageUrl },
            thumbUrl = thumbs.getOrNull(offset)?.takeIf { it.isNotBlank() && it != imageUrl },
        )
    }
}
