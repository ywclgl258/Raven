package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Cached independently of CDN choice so retries can rotate servers without another API request. */
internal sealed interface NhentaiResponse
internal class NhentaiRaw(val element: JsonElement) : NhentaiResponse
internal class NhentaiListing(
    val cards: List<NhentaiCard>,
    val totalPages: Int,
    val rawCount: Int = cards.size,
) : NhentaiResponse

internal class NhentaiGallery(
    val card: NhentaiCard,
    val pages: List<NhentaiImage?>?,
    val tags: List<NhentaiTag>,
) : NhentaiResponse

internal class NhentaiCard(
    val id: String,
    val mediaId: String,
    val title: String,
    val japanese: String,
    val thumbnail: String,
    val width: Int,
    val height: Int,
    val pageCount: Int,
    val favorites: Long?,
    val uploadDate: Long,
)

internal class NhentaiImage(
    val number: Int,
    val path: String,
    val thumbnail: String,
    val width: Int,
    val height: Int,
)

internal class NhentaiTag(val type: String, val name: String, val count: Int)

private fun RustParsers.Frame.readCard() = NhentaiCard(
    id = text(), mediaId = text(), title = text(), japanese = text(), thumbnail = text(),
    width = int(), height = int(), pageCount = int(), favorites = if (flag()) long() else null,
    uploadDate = long(),
)

internal fun NhentaiSitePlugin.decodeListing(body: String): NhentaiListing {
    RustParsers.parseText(366, body) {
        val total = int().also { require(it > 0) }
        val cards = buildList<NhentaiCard> { while (hasRemaining()) add(readCard()) }
        NhentaiListing(cards, total)
    }?.let { return it }
    // A nonempty, entirely corrupt listing is refused by op 366. Keep the original
    // row count so parseFeed can distinguish that failure from a genuine empty page.
    val root = parseApiJson(body)
    val rows: JsonArray
    val total: Int
    if (root is JsonArray) {
        rows = root
        total = 1
    } else {
        val obj = root.asObjectOrThrow("nhentai 列表响应格式无效")
        rows = obj["result"]?.asArrayOrNull()
            ?: throw SiteException.ParseError("nhentai 未返回画廊列表", siteId = SiteId.NHENTAI)
        total = obj.intOrZero("num_pages").coerceAtLeast(1)
    }
    return NhentaiListing(rows.mapNotNull { it.asObjectOrNull()?.card() }, total, rows.size)
}

internal fun NhentaiSitePlugin.decodeGallery(body: String): NhentaiGallery {
    RustParsers.parseText(367, body) {
        val card = readCard()
        val count = int().also { require(it > 0 && (card.pageCount <= 0 || card.pageCount == it)) }
        val pages = buildList {
            repeat(count) { add(NhentaiImage(it + 1, text(), text(), int(), int())) }
        }
        val tags = buildList {
            while (hasRemaining()) add(NhentaiTag(text(), text(), int()))
        }
        NhentaiGallery(card, pages, tags)
    }?.let { return it }
    // Op 367 only encodes complete, sequential pages. Preserve the reported numbers
    // here because a single-page retry can still succeed when the full gallery fails.
    val root = parseApiJson(body).asObjectOrThrow("nhentai 画廊详情格式无效")
    val pages = root["pages"]?.asArrayOrNull()?.map { el ->
        val obj = el.asObjectOrNull() ?: return@map null
        NhentaiImage(
            obj.intOrZero("number"), obj.stringOrEmpty("path"),
            obj.stringOrEmpty("thumbnail").ifBlank { obj.stringOrEmpty("thumb_path") },
            obj.intOrZero("width"), obj.intOrZero("height"),
        )
    }
    val tags = root["tags"]?.asArrayOrNull()?.mapNotNull { el ->
        val obj = el.asObjectOrNull() ?: return@mapNotNull null
        val name = obj.stringOrEmpty("name").ifBlank { return@mapNotNull null }
        NhentaiTag(obj.stringOrEmpty("type").lowercase(), name, obj.intOrZero("count"))
    }.orEmpty()
    return NhentaiGallery(root.card(), pages, tags)
}

private fun JsonObject.card(): NhentaiCard {
    val title = this["title"]?.asObjectOrNull()
    val japanese = stringOrEmpty("japanese_title").ifBlank { title?.stringOrEmpty("japanese").orEmpty() }
    val thumbnail = this["thumbnail"]
    val thumb = thumbnail?.asObjectOrNull()
    return NhentaiCard(
        id = stringOrEmpty("id"),
        mediaId = stringOrEmpty("media_id"),
        title = stringOrEmpty("english_title")
            .ifBlank { title?.stringOrEmpty("english").orEmpty() }
            .ifBlank { japanese }
            .ifBlank { title?.stringOrEmpty("pretty").orEmpty() },
        japanese = japanese,
        thumbnail = thumb?.stringOrEmpty("path") ?: thumbnail?.stringOrNull().orEmpty(),
        width = intOrZero("thumbnail_width").takeIf { it > 0 } ?: thumb?.intOrZero("width") ?: 0,
        height = intOrZero("thumbnail_height").takeIf { it > 0 } ?: thumb?.intOrZero("height") ?: 0,
        pageCount = intOrZero("num_pages"),
        favorites = longOrNull("num_favorites"),
        uploadDate = longOrNull("upload_date") ?: 0L,
    )
}
