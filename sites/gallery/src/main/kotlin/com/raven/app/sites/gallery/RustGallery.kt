package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort

/** Only a relative path crosses the native boundary. Site ownership stays with the descriptor. */
internal fun FeedRequest.rustGalleryUrl(
    operation: Int,
    base: String,
    sectionId: String = section?.trim().orEmpty(),
    categoryId: String = category?.trim().orEmpty(),
    options: RustParsers.Packet.() -> Unit = {},
): String? = RustParsers.request(operation, {
    int(page.coerceAtLeast(1))
    text(scope.name)
    text(query?.trim().orEmpty())
    text(categoryId)
    text(sectionId)
    int(if (sort == FeedSort.POPULAR) 1 else 0)
    options()
}) {
    val path = text()
    require(path.startsWith('/') && !path.startsWith("//"))
    base + path
}

/** One group per source attribute. srcset candidates in a group are ranked best first. */
internal fun RustParsers.Frame.imageSources(base: String): List<String> {
    val groups = int().also { require(it in 0..11) }
    return buildList {
        repeat(groups) {
            val candidates = int().also { require(it in 0..65536) }
            var selected: String? = null
            repeat(candidates) {
                val raw = text()
                if (selected == null) selected = GalleryUrlUtils.resolveAbsoluteUrl(raw, base)
            }
            selected?.let { add(it) }
        }
    }
}

internal class GalleryMediaNode(val anchor: String?, val original: Boolean, val sources: List<String>)

internal class GalleryMediaDocument(val current: Int, val heading: String, val nodes: List<GalleryMediaNode>)

internal fun imageNodeParser(spec: ImageExtractionSpec.DomImages, mode: Int, indexed: Boolean = false) =
    SitePageParser(223) { imageRequest(spec, mode, indexed) }

internal fun GalleryHttpPage.rustImageNodes(
    spec: ImageExtractionSpec.DomImages,
    mode: Int,
    indexed: Boolean = false,
): GalleryMediaDocument? =
    imageNodeParser(spec, mode, indexed).decode(html, parsedFrame) { mediaNodes(location) }

internal fun RustParsers.Packet.imageRequest(
    spec: ImageExtractionSpec.DomImages, mode: Int, indexed: Boolean = false,
) {
    int(mode)
    strings(if (spec.strictPrimaryContainer) spec.containerSelectors.take(1) else spec.containerSelectors)
    text(if (mode == 1) "a.imageclick-imgbox[href]" else spec.imageSelector)
    strings(spec.excludedContainerSelectors)
    text(spec.originalAnchorSelector.orEmpty())
    text(if (indexed) spec.contentPageLinkSelector else "")
    strings(if (mode < 2) GalleryImageExtraction.chromeAltLabels else emptySet())
}

internal fun RustParsers.Frame.mediaNodes(location: String): GalleryMediaDocument {
    val current = int()
    val heading = text()
    val nodes = buildList {
        while (hasRemaining()) {
            val href = GalleryUrlUtils.resolveAbsoluteUrl(text(), location)
            val original = int() == 1
            add(GalleryMediaNode(href, original, imageSources(location)))
        }
    }
    return GalleryMediaDocument(current, heading, nodes)
}
