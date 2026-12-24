package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Optional

/**
 * Stateless multi-page gallery addressing for photo-set archives.
 *
 * Every flat gallery page carries `<contentPageUrl>#<flatIndex>-<contentPage>-<offset>`:
 * - `flatIndex`: 1-based global page index in the photo book (`1..totalPages`).
 * - `contentPage`: 1-based article pagination index (`1..contentPageCount`).
 * - `offset`: 0-based image index within `contentPage`.
 *
 * Because all three coordinates travel inside the URL fragment, readers and downloaders can
 * deterministically resolve any sparse page after a process restart without caching page sizes.
 * If the remote site shifts images across content pages, [resolveImage] tolerates up to
 * [MAX_DRIFT_PAGES] (4) forward content pages while preserving the original page identity.
 */
data class PhotoPageIdentity(
    val canonicalUrl: String,
    val flatIndex: Int,
    val contentPage: Int,
    val offset: Int,
)

object PhotoPageAddress {
    const val MAX_DRIFT_PAGES: Int = 4

    fun encode(
        contentPageUrl: String,
        flatIndex: Int,
        contentPage: Int,
        offset: Int,
    ): String {
        require(flatIndex > 0) { "flatIndex must be >= 1, was $flatIndex" }
        require(contentPage > 0) { "contentPage must be >= 1, was $contentPage" }
        require(offset >= 0) { "offset must be >= 0, was $offset" }
        val base = HtmlUrlCleaner.stripFragment(contentPageUrl)
        return "$base#$flatIndex-$contentPage-$offset"
    }

    /**
     * Decodes a stateless `#flatIndex-contentPage-offset` URL, verifying strict HTTPS and site host ownership.
     */
    fun decode(
        descriptor: SiteDescriptor,
        rawUrl: String,
        canonicalizePostUrl: (String) -> String?,
    ): PhotoPageIdentity? {
        val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        val host = uri.host?.lowercase() ?: return null
        if (!descriptor.matchesHost(host)) return null

        val canonical = canonicalizePostUrl(rawUrl) ?: return null
        val fragment = uri.rawFragment.orEmpty()
        return RustParsers.parseText(211, fragment) {
            val flatIndex = int()
            if (flatIndex == 0) return@parseText Optional.empty<PhotoPageIdentity>()
            val identity = PhotoPageIdentity(canonical, flatIndex, int(), int()).also {
                require(it.flatIndex > 0 && it.contentPage > 0 && it.offset >= 0)
            }
            Optional.of(identity)
        }?.orElse(null)
    }

    /**
     * Flattens variable-length content pages into deterministic 1-based [GalleryPage] entries.
     * Supports uneven middle or trailing pages without assuming fixed page sizes.
     */
    fun buildPages(
        pageSizes: List<Int>,
        contentPageUrlFor: (contentPage: Int) -> String,
        resolvedImagesByPage: Map<Int, List<String>> = emptyMap(),
        resolvedThumbsByPage: Map<Int, List<String?>> = emptyMap(),
    ): List<GalleryPage> {
        require(pageSizes.isNotEmpty() && pageSizes.all { it > 0 }) {
            "Each content page must contain at least one image"
        }
        val pageUrls = pageSizes.indices.map { HtmlUrlCleaner.stripFragment(contentPageUrlFor(it + 1)) }
        fun pageAt(index: Int, page: Int, offset: Int, address: String): GalleryPage {
            val image = resolvedImagesByPage[page]?.getOrNull(offset).orEmpty()
            val thumb = resolvedThumbsByPage[page]?.getOrNull(offset)
            return GalleryPage(
                index = index,
                pageUrl = address,
                imageUrl = image,
                thumbUrl = thumb?.takeIf { it.isNotBlank() && it != image },
            )
        }
        val total = pageSizes.sumOf { it.toLong() }
        require(total <= Int.MAX_VALUE) { "Gallery exceeds the flat index range" }
        return buildList<GalleryPage> {
            var row = 0
            var offset = 0
            while (row < pageSizes.size) {
                val first = row
                val start = offset
                val completed = size
                // Bound both directions by the smaller JNI request limit. Each expanded
                // row covers its input URL plus three integers and up to 33 suffix bytes.
                var budget = (2 shl 20) - 16
                val counts = buildList<Int> {
                    while (row < pageSizes.size) {
                        val rowBytes = pageUrls[row].encodeToByteArray().size + 45
                        val count = minOf(pageSizes[row] - offset, budget / rowBytes)
                        if (count == 0) break
                        add(count)
                        budget -= count * rowBytes
                        offset += count
                        if (offset < pageSizes[row]) break
                        row++
                        offset = 0
                    }
                }
                require(counts.isNotEmpty()) { "Content page URL exceeds JNI capacity" }
                val batch = checkNotNull(RustParsers.request(210, {
                    if (completed > 0) {
                        int(-(first + 1))
                        int(completed)
                        int(start)
                    }
                    int(counts.size)
                    counts.forEachIndexed { index, count ->
                        int(count)
                        text(pageUrls[first + index])
                    }
                }) {
                    buildList<GalleryPage> {
                        counts.forEachIndexed { index, count ->
                            repeat(count) { i ->
                                val page = int()
                                val position = int()
                                require(page == first + index + 1 && position == i + (if (index == 0) start else 0))
                                add(pageAt(completed + size + 1, page, position, text()))
                            }
                        }
                    }
                }) { "Rust op 210 unavailable" }
                addAll(batch)
            }
        }
    }

    /**
     * Resolves a single page's image URL with up to [MAX_DRIFT_PAGES] forward drift tolerance.
     * Keeps [identity.flatIndex] and [rawPageUrl] intact even when the image has shifted to a later page.
     */
    suspend fun resolveImage(
        identity: PhotoPageIdentity,
        rawPageUrl: String,
        siteId: SiteId,
        loadContentPage: suspend (canonicalUrl: String, contentPage: Int) -> List<String>,
    ): GalleryPage {
        var currentPage = identity.contentPage
        var currentOffset = identity.offset
        repeat(MAX_DRIFT_PAGES) {
            val images = loadContentPage(identity.canonicalUrl, currentPage)
            if (images.isEmpty()) {
                throw SiteException.ParseError(
                    message = "图集第 $currentPage 分页未返回图片",
                    siteId = siteId,
                )
            }
            if (currentOffset in images.indices) {
                return GalleryPage(
                    index = identity.flatIndex,
                    pageUrl = rawPageUrl,
                    imageUrl = images[currentOffset],
                )
            }
            if (currentOffset < 0) {
                throw SiteException.ParseError(
                    message = "图集页码偏移无效",
                    siteId = siteId,
                )
            }
            currentOffset -= images.size
            currentPage++
        }
        throw SiteException.ParseError(
            message = "图集分页结构发生变化，请刷新后重试",
            siteId = siteId,
        )
    }
}
