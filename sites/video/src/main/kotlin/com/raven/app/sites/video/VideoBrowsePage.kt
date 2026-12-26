package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.SitePageParser

internal data class VideoBrowsePage(val items: List<MediaItem>, val pages: Int?, val links: List<String>)
internal data class VideoBrowseLink(val href: String, val title: String, val label: String)

internal data class PublicVideoDetail(
    val schema: VideoJsonLdSupport.JsonLdVideoMetadata?,
    val title: String,
    val fallback: String,
    val description: String,
    val covers: List<String>,
    val tags: List<String>,
    val related: List<MediaItem>,
    val rou: RouDetailFields? = null,
    val iframe: String? = null,
    val menu: MenuPlayerFields? = null,
)

internal data class MenuPlayerFields(
    val streamHint: String?,
    val posters: List<String>,
    val sources: List<NativeVideoSource>,
    val identity: List<String>,
    val codes: List<Pair<String, String>>,
)

internal fun RustParsers.Frame.videoSources() =
    List(count(8)) { NativeVideoSource(text(), text()) }

internal data class RouDetailFields(
    val duration: String,
    val date: String,
    val labels: List<String>,
    val categories: List<Pair<String, String>>,
    val series: List<Pair<String, String>>,
    val metadata: MediaItem?,
)

internal class VideoBrowseCard(
    val title: String,
    val fallback: String,
    val duration: Int?,
    val views: Long?,
    val rating: Float?,
    val quality: Int,
    val dates: List<String>,
    val images: List<String>,
    val links: List<VideoBrowseLink>,
) {
    val extra: Map<String, String> get() = if (quality > 0) mapOf("filter.标注画质" to "${quality}p") else emptyMap()
}

/** Keep site URL validation, redirects and empty-list errors with the host. */
internal enum class VideoBrowse(private val operation: Int, private val detailOperation: Int? = null) {
    Hohoj(170, 197),
    Rouvideo(171, 137),
    MxFuns(172),
    MxFunsSearch(136),
    JavGuru(173, 182),
    Xasiat(174, 183),
    JavMenu(175, 199),
    ;

    val listingParser = SitePageParser(operation)
    val detailParser = detailOperation?.let { SitePageParser(it) }

    fun parse(
        html: String, location: String, frame: ByteArray? = null, map: (VideoBrowseCard) -> MediaItem?,
    ): VideoBrowsePage? =
        listingParser.decode(html, frame) {
            val provider = this@VideoBrowse
            if (!hasRemaining() && (provider == Rouvideo || provider == Xasiat || provider == JavMenu)) {
                return@decode NativeVideoResult.invalid(operation)
            }
            val pages = int().takeIf { it >= 0 }
            val links = strings().mapNotNull { absolute(location, it) }
            val explicitEmpty = !hasRemaining() &&
                (provider == Hohoj || provider == MxFunsSearch || provider == Rouvideo)
            VideoBrowsePage(cards(location, map), pages, links)
                .takeIf { explicitEmpty || it.items.isNotEmpty() }
                ?.let { NativeVideoResult(it) }
        }?.value

    fun detail(page: VideoHtmlPage, map: (VideoBrowseCard) -> MediaItem?): PublicVideoDetail? {
        return detailParser?.decode(page.html, page.frame) {
            val iframe = if (this@VideoBrowse == Hohoj) text() else null
            val menu = if (this@VideoBrowse == JavMenu) {
                if (flag()) {
                    MenuPlayerFields(text(), listOf(text(), text()), videoSources(), emptyList(), anchors())
                } else {
                    MenuPlayerFields(null, emptyList(), emptyList(), listOf(text(), text()), anchors())
                }
            } else null
            val metadata = if (this@VideoBrowse == Rouvideo) {
                RouvideoCatalog.readCard(this, RouvideoSitePlugin.BASE_URL)
            } else null
            val schema = if (flag()) VideoJsonLdSupport.readSchema(this).metadata else null
            val title = text()
            val fallback = text()
            val description = text()
            val covers = strings()
            val tags = strings()
            val extra = if (this@VideoBrowse == Rouvideo) {
                RouDetailFields(text(), text(), strings(), anchors(), anchors(), metadata)
            } else null
            PublicVideoDetail(
                schema, title, fallback, description, covers, tags,
                cards(page.location, map), extra, iframe, menu,
            )
        }
    }

    private fun RustParsers.Frame.cards(location: String, map: (VideoBrowseCard) -> MediaItem?): List<MediaItem> =
        buildList<MediaItem> {
            while (hasRemaining()) {
                val card = VideoBrowseCard(
                    title = text(),
                    fallback = text(),
                    duration = int().takeIf { it > 0 },
                    views = long().takeIf { it >= 0L },
                    rating = Float.fromBits(int()).takeIf { it in 0f..5f },
                    quality = int(),
                    dates = strings(),
                    images = strings(),
                    links = buildList {
                        repeat(count(12)) {
                            val raw = text()
                            val href = if (this@VideoBrowse == Hohoj || this@VideoBrowse == Rouvideo) {
                                raw
                            } else {
                                absolute(location, raw).orEmpty()
                            }
                            add(VideoBrowseLink(href, text(), text()))
                        }
                    },
                )
                require(card.links.isNotEmpty())
                map(card)?.let { add(it) }
            }
        }.distinctBy(MediaItem::id)

    private fun RustParsers.Frame.strings(): List<String> = buildList {
        repeat(count(4)) { add(text()) }
    }

    private fun RustParsers.Frame.anchors(): List<Pair<String, String>> = buildList {
        repeat(count(8)) { add(text() to text()) }
    }

    private fun absolute(base: String, raw: String): String? {
        val href = if (raw.startsWith('?')) base.substringBefore('#').substringBefore('?') + raw else raw
        return VideoSiteSupport.resolveAbsolute(base, href).ifBlank { null }
    }
}
