package com.raven.app.sites.gallery

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** Extracts this album's md/lg/xl image variants from Astro DOM, islands and inline scripts. */
internal object CosersloveImageExtractor {
    private const val MEDIUM_VARIANT_RANK = 20
    private const val ORIGINAL_VARIANT_RANK = 50

    fun extractAlbumImages(
        document: Document,
        mainScope: Element,
        albumId: String,
    ): List<ParsedAlbumImage> {
        val grouped = LinkedHashMap<String, MutableList<PicVariant>>()

        fun recordCandidate(rawUrl: String?) {
            if (rawUrl.isNullOrBlank()) return
            val pic = CosersloveSite.normalizeAlbumPicUrl(rawUrl, albumId) ?: return
            val list = grouped.getOrPut(pic.imageUuid) { mutableListOf() }
            if (list.none { it.url == pic.url }) list += pic
        }

        for (anchor in mainScope.select("a[href]")) {
            recordCandidate(anchor.attr("href"))
            recordCandidate(anchor.attr("data-src"))
            recordCandidate(anchor.attr("data-full"))
            recordCandidate(anchor.attr("data-original"))
        }
        for (source in mainScope.select("picture source[srcset], picture source[data-srcset]")) {
            for (attr in listOf("srcset", "data-srcset")) {
                GallerySrcset.candidates(source.attr(attr)).forEach { recordCandidate(it.url) }
            }
        }
        for (img in mainScope.select("img")) {
            for (attr in IMAGE_URL_ATTRS) recordCandidate(img.attr(attr))
            for (attr in IMAGE_SRCSET_ATTRS) {
                GallerySrcset.candidates(img.attr(attr)).forEach { recordCandidate(it.url) }
            }
        }

        for (island in document.select("astro-island[props]")) {
            val decoded = Parser.unescapeEntities(island.attr("props"), false)
            extractPicUrlsFromRawText(decoded, albumId).forEach(::recordCandidate)
        }
        for (script in document.select("script")) {
            val data = script.data()
            if (data.contains(albumId, ignoreCase = true)) {
                extractPicUrlsFromRawText(data, albumId).forEach(::recordCandidate)
            }
        }

        if (grouped.isNotEmpty()) return grouped.values.map(::buildParsedAlbumImage)
        return extractFallbackImages(mainScope, albumId)
    }

    private fun extractFallbackImages(mainScope: Element, albumId: String): List<ParsedAlbumImage> {
        val fallback = LinkedHashMap<String, ParsedAlbumImage>()
        for (img in mainScope.select("img")) {
            if (CosersloveSite.isChromeNavigationElement(img)) continue
            val parentAlbumHref = img.closest("a[href*=/album/]")?.attr("href")
            if (parentAlbumHref != null) {
                val linkedAlbumId = GalleryUrlUtils.parseUri(parentAlbumHref)
                    ?.rawPath
                    ?.let(CosersloveSite::extractAlbumIdFromPath)
                if (linkedAlbumId != null && linkedAlbumId != albumId) continue
            }
            val candidates = GalleryUrlUtils.extractGalleryImageCandidates(
                element = img,
                baseUrl = "${CosersloveSite.ORIGIN}/",
                preferAnchorHref = true,
                allowedUrlSubstrings = setOf(CosersloveSite.MEDIA_HOST),
            ).filter(CosersloveSite::isTrustedMediaUrl)
            val best = candidates.firstOrNull() ?: continue
            val thumb = candidates.lastOrNull()?.takeIf { it != best }
            fallback.putIfAbsent(
                best,
                ParsedAlbumImage(
                    imageUuid = best,
                    imageUrl = best,
                    thumbUrl = thumb,
                    originalImageUrl = null,
                ),
            )
        }
        return fallback.values.toList()
    }

    private fun buildParsedAlbumImage(variants: List<PicVariant>): ParsedAlbumImage {
        val sortedAsc = variants.sortedBy { it.rank }
        val lowest = sortedAsc.first()
        val highest = sortedAsc.last()
        val original = highest.takeIf { it.rank >= ORIGINAL_VARIANT_RANK }
        val standard = if (original != null) {
            sortedAsc.lastOrNull { it.rank < ORIGINAL_VARIANT_RANK && it.rank >= MEDIUM_VARIANT_RANK }
                ?: sortedAsc.lastOrNull { it.rank < ORIGINAL_VARIANT_RANK }
                ?: original
        } else {
            highest
        }
        val thumb = lowest.takeIf { it.url != standard.url }
        return ParsedAlbumImage(
            imageUuid = standard.imageUuid,
            imageUrl = standard.url,
            thumbUrl = thumb?.url,
            originalImageUrl = original?.url?.takeIf { it != standard.url || original.rank >= ORIGINAL_VARIANT_RANK },
        )
    }

    private fun extractPicUrlsFromRawText(raw: String, albumId: String): List<String> {
        val unescaped = raw.replace("\\/", "/")
        val matches = mutableListOf<String>()
        for (match in CosersloveSite.picUrlInTextRegex.findAll(unescaped)) {
            if (match.groupValues[2].equals(albumId, ignoreCase = true)) {
                matches += "https://${CosersloveSite.MEDIA_HOST}${match.groupValues[1]}"
            }
        }
        return matches
    }

    private val IMAGE_URL_ATTRS = listOf(
        "data-orig-file", "data-full-url", "data-full", "data-original",
        "data-large-file", "data-lazy-src", "data-src", "src",
    )
    private val IMAGE_SRCSET_ATTRS = listOf("data-lazy-srcset", "data-srcset", "srcset")
}
