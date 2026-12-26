package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePageParser
import kotlinx.serialization.json.JsonElement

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

private fun RustParsers.Frame.readStatus(rootError: String) {
    val message = when (int()) {
        0 -> return
        1 -> "nhentai JSON 解析失败"
        2 -> rootError
        3 -> "nhentai 未返回画廊列表"
        else -> error("Unknown nhentai response status")
    }
    // Strict callers expect malformed responses to fail without recording legacy execution.
    check(!RustContract.legacyViolation()) { message }
    throw SiteException.ParseError(message, siteId = SiteId.NHENTAI)
}

internal val listingParser = SitePageParser(366, large = true)
internal val galleryParser = SitePageParser(367, large = true)

internal fun NhentaiSitePlugin.decodeListing(body: String, frame: ByteArray? = null): NhentaiListing =
    checkNotNull(listingParser.decode(body.ifEmpty { " " }, frame) {
        readStatus("nhentai 列表响应格式无效")
        val total = int().also { require(it > 0) }
        val rawCount = int().also { require(it >= 0) }
        val cards = buildList<NhentaiCard> { while (hasRemaining()) add(readCard()) }
        require(cards.size <= rawCount)
        NhentaiListing(cards, total, rawCount)
    }) { "Rust op 366 unavailable" }

internal fun NhentaiSitePlugin.decodeGallery(body: String, frame: ByteArray? = null): NhentaiGallery =
    checkNotNull(galleryParser.decode(body.ifEmpty { " " }, frame) {
        readStatus("nhentai 画廊详情格式无效")
        val card = readCard()
        val pages = if (flag()) {
            List<NhentaiImage?>(count(Int.SIZE_BYTES)) {
                if (flag()) NhentaiImage(int(), text(), text(), int(), int()) else null
            }
        } else {
            null
        }
        val tags = List(count(3 * Int.SIZE_BYTES)) { NhentaiTag(text(), text(), int()) }
        if (card.mediaId.isBlank() && pages == null) {
            check(!RustContract.legacyViolation()) { "nhentai 画廊缺少媒体信息" }
        }
        NhentaiGallery(card, pages, tags)
    }) { "Rust op 367 unavailable" }
