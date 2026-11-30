package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.math.BigInteger
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jsoup.nodes.Document

/**
 * Pure JSON, HTML, and obfuscated image-list decoders for [HipmhSitePlugin].
 */
internal class HipmhParser(
    private val descriptor: SiteDescriptor,
    private val json: Json,
) {

    data class ParsedWorkDetail(
        val title: String,
        val coverUrl: String,
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val categories: List<TagRef>,
        val statusLabel: String?,
        val description: String,
        val configMid: String?,
        val related: List<MediaItem>,
    )

    fun parseMangaSummary(obj: JsonObject): MediaItem? {
        val mid = obj.safeString("mid").takeIf { it.isNotBlank() } ?: return null
        val title = obj.safeString("title").takeIf { it.isNotBlank() } ?: return null
        val coverPath = obj.safeString("vertical_image_url").ifBlank { obj.safeString("cover_image_url") }
        return MediaItem(
            siteId = SiteId.HIPMH,
            id = mid,
            url = "${descriptor.baseUrl}/works/$mid",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = normalizeCoverUrl(coverPath),
            views = obj.safeLong("views")?.takeIf { it > 0L },
            dateLabel = obj.safeString("updated_at").ifBlank { obj.safeString("last_update") }.ifBlank { null },
            author = parseListingAuthor(obj),
            tags = parseListingTags(obj),
        )
    }

    fun parseSearchMangaSummary(obj: JsonObject): MediaItem? {
        val mid = obj.safeString("id").ifBlank { obj.safeString("mid") }.takeIf { it.isNotBlank() } ?: return null
        val title = obj.safeString("title").takeIf { it.isNotBlank() } ?: return null
        val coverPath = obj.safeString("vertical_image_url")
            .ifBlank { obj.safeString("cover_image_url") }
            .ifBlank { obj.safeString("cover_url") }
        return MediaItem(
            siteId = SiteId.HIPMH,
            id = mid,
            url = "${descriptor.baseUrl}/works/$mid",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = normalizeCoverUrl(coverPath),
            views = obj.safeLong("views")?.takeIf { it > 0L },
            dateLabel = obj.safeString("updated_at").ifBlank { obj.safeString("last_update") }.ifBlank { null },
            author = parseListingAuthor(obj),
            tags = parseListingTags(obj),
        )
    }

    fun parseWorkDetail(doc: Document, mid: String): ParsedWorkDetail {
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
            ?: doc.title().substringBefore(" - ").ifBlank { "作品 $mid" }
        val rawCover = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty().trim()
            .ifBlank { doc.selectFirst("[data-cover]")?.attr("data-cover").orEmpty().trim() }
        val cover = normalizeCoverUrl(rawCover)

        val authors = doc.select("a[href^=/author/]").mapNotNull { el ->
            val name = HtmlUrlCleaner.cleanText(el.text())
            if (name.isBlank()) null else AuthorRef(id = name, name = name, url = el.absUrl("href"))
        }.distinctBy { it.name }
        val tags = doc.select("#d-tab-info a[href^=/tag/]").mapNotNull { el ->
            val label = HtmlUrlCleaner.cleanText(el.text()).removePrefix("#").trim()
            if (label.isBlank()) null else TagRef(slug = label, label = label, url = el.absUrl("href"))
        }.distinctBy { it.label }
        val altTitles = doc.select("[data-alt-title-list] > [title]").mapNotNull { el ->
            HtmlUrlCleaner.cleanText(el.attr("title")).takeIf { it.isNotBlank() }
        }
        val statusLabel = when {
            doc.select("a[href=/ongoing][title=連載中], a[href=/status/ongoing][title=連載中]").isNotEmpty() -> "連載中"
            doc.select("a[href=/completed][title=完結], a[href=/status/completed][title=完結]").isNotEmpty() -> "已完結"
            else -> null
        }
        val categories = if (!statusLabel.isNullOrBlank()) {
            listOf(TagRef(slug = statusLabel, label = statusLabel, namespace = "status"))
        } else {
            emptyList()
        }
        val infoText = doc.select("#d-info-content p")
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (altTitles.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("別名：").append(altTitles.joinToString(" / "))
            }
            if (infoText.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(infoText)
            }
        }
        val configMid = doc.selectFirst("#chapters-config[data-mid]")?.attr("data-mid")
            ?.trim()?.takeIf { it.isNotBlank() }
        val related = parseRelatedWorks(doc, mid)
        return ParsedWorkDetail(
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = cover,
            authors = authors,
            tags = tags,
            categories = categories,
            statusLabel = statusLabel,
            description = description,
            configMid = configMid,
            related = related,
        )
    }

    fun parseRelatedWorks(doc: Document, selfMid: String): List<MediaItem> {
        val seen = LinkedHashMap<String, MediaItem>()
        doc.select("a[href^=/works/]").forEach { anchor ->
            val href = anchor.attr("href").trim()
            val slug = href.removePrefix("/works/").substringBefore('?').substringBefore('#').trim('/')
            if (slug.isBlank() || slug == selfMid || slug.contains('/')) return@forEach
            val container = anchor.closest("article, li, .comic-card, .manga-item, .work-card, div") ?: anchor
            val title = HtmlUrlCleaner.cleanText(
                anchor.attr("title")
                    .ifBlank { container.selectFirst("h3, h4, .title, .name")?.text().orEmpty() }
                    .ifBlank { anchor.text() },
            )
            if (title.isBlank()) return@forEach
            val rawCover = container.selectFirst("img")?.let { img ->
                img.attr("data-src").ifBlank { img.attr("src") }
            }.orEmpty()
            seen.putIfAbsent(
                slug,
                MediaItem(
                    siteId = SiteId.HIPMH,
                    id = slug,
                    url = "${descriptor.baseUrl}/works/$slug",
                    kind = MediaKind.SERIAL_COMIC,
                    title = title,
                    coverUrl = normalizeCoverUrl(rawCover),
                ),
            )
        }
        return seen.values.toList()
    }

    fun swapReadingLineHost(url: String): String {
        val parsed = ComicUrl.parse(url) ?: return url
        val swapped = when (parsed.host) {
            "hip-tx-1.s3imgs.top" -> "hip-cf-1.s3imgs.top"
            "hip-cf-1.s3imgs.top" -> "hip-tx-1.s3imgs.top"
            "hip-tx-s1.s3imgs.top" -> "hip-cf-s1.s3imgs.top"
            "hip-cf-s1.s3imgs.top" -> "hip-tx-s1.s3imgs.top"
            else -> return url
        }
        return parsed.withHost(swapped).toString()
    }

    fun buildApiHid(frontendHid: String): String? {
        val head = frontendHid.substringBefore('-')
        val suffix = frontendHid.substringAfter('-', "")
        val decoded = runCatching { decodeBase64Url(head) }.getOrNull() ?: return null
        val chapterPart = decoded.substringAfter('-', "")
        if (!chapterPart.startsWith("c:")) return null
        return encodeBase64Url(chapterPart) + if (suffix.isNotEmpty()) "-$suffix" else ""
    }

    fun decodeImages(encoded: String): List<String> {
        if (!encoded.startsWith("qM9") || !encoded.endsWith("Z7") || encoded.length <= 10) {
            return emptyList()
        }
        val body = encoded.substring(3, encoded.length - 2)
        if (body.length < 6) return emptyList()
        val tailLength = (body.length - 5) / 3
        val headLength = (body.length - 5 - tailLength) / 2
        if (tailLength <= 0 || headLength <= 0) return emptyList()

        val sentinel1 = body.substring(headLength, headLength + 2)
        val sentinel2Start = body.length - 3 - tailLength
        val sentinel2 = body.substring(sentinel2Start, sentinel2Start + 3)
        val hasSentinels = sentinel1 == "Vx" && sentinel2 == "pL0"

        val head = body.take(headLength)
        val mid = body.substring(headLength + 2, sentinel2Start)
        val tail = body.takeLast(tailLength)
        val base64 = (tail + head + mid).chunked(7)
            .mapIndexed { index, block -> if (index % 2 == 1) block.reversed() else block }
            .joinToString("")
            .mapNotNull { ch ->
                val idx = ENCODED_ALPHABET.indexOf(ch)
                if (idx >= 0) DECODED_ALPHABET[idx] else null
            }
            .joinToString("")
        val decoded = runCatching { decodeBase64Url(base64) }.getOrNull() ?: return emptyList()
        val parsed = runCatching {
            (json.parseToJsonElement(decoded) as? JsonArray).orEmpty().mapNotNull { it.safePrimitiveContent() }
        }.getOrDefault(emptyList())
        if (!hasSentinels && parsed.isEmpty()) {
            throw SiteException.ParseError("嬉皮漫畫图片编码格式已变更", siteId = SiteId.HIPMH)
        }
        return parsed
    }

    fun decoyIndex(size: Int, orderId: Long, sid: Long): Int? {
        if (size <= 1) return null
        val key = (sid.toBigInteger() * DECOY_SID_FACTOR)
            .xor(size.toBigInteger() * DECOY_SIZE_FACTOR)
            .mod(size.toBigInteger())
        return orderId.toBigInteger().xor(key).takeIf { it in BigInteger.ZERO..<size.toBigInteger() }?.toInt()
    }

    fun encodeBase64Url(raw: String): String =
        Base64.UrlSafe.encode(raw.toByteArray(Charsets.UTF_8)).trimEnd('=')

    fun normalizeCoverUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isBlank() -> ""
            trimmed.startsWith("http", ignoreCase = true) -> trimmed
            else -> "${HipmhSitePlugin.COVER_BASE}/${trimmed.trimStart('/')}"
        }
    }

    private fun parseListingAuthor(obj: JsonObject): AuthorRef? {
        val raw = obj["author"] ?: obj["authors"] ?: return null
        val name = when (raw) {
            is JsonPrimitive -> HtmlUrlCleaner.cleanText(raw.contentOrNull.orEmpty())
            is JsonObject -> HtmlUrlCleaner.cleanText(raw.safeString("name"))
            is JsonArray -> raw.firstNotNullOfOrNull { el ->
                when (el) {
                    is JsonPrimitive -> HtmlUrlCleaner.cleanText(el.contentOrNull.orEmpty()).takeIf { it.isNotBlank() }
                    is JsonObject -> HtmlUrlCleaner.cleanText(el.safeString("name")).takeIf { it.isNotBlank() }
                    else -> null
                }
            }.orEmpty()
        }
        return name.takeIf { it.isNotBlank() }?.let { AuthorRef(id = it, name = it) }
    }

    private fun parseListingTags(obj: JsonObject): List<TagRef> {
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        fun addTag(rawSlug: String, rawLabel: String) {
            val label = HtmlUrlCleaner.cleanText(rawLabel).trim()
            val slug = rawSlug.trim().ifEmpty { label }
            if (label.isEmpty() || slug.isEmpty()) return
            if (seen.add(slug.lowercase())) {
                result.add(TagRef(slug = slug, label = label))
            }
        }
        for (field in listOf("tags", "genres", "categories", "category", "themes")) {
            val el = obj[field] ?: continue
            when (el) {
                is JsonArray -> {
                    for (entry in el) {
                        when (entry) {
                            is JsonPrimitive -> {
                                val text = entry.contentOrNull.orEmpty().trim()
                                if (text.isNotEmpty()) addTag(text, text)
                            }
                            is JsonObject -> {
                                val name = entry.safeString("name")
                                    .ifBlank { entry.safeString("title") }
                                    .ifBlank { entry.safeString("label") }
                                val slug = entry.safeString("slug")
                                    .ifBlank { entry.safeString("path_word") }
                                    .ifBlank { name }
                                if (name.isNotEmpty()) addTag(slug, name)
                            }
                            else -> Unit
                        }
                    }
                }
                is JsonPrimitive -> {
                    el.contentOrNull.orEmpty()
                        .split(',', '，', '/', '|')
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                        .forEach { addTag(it, it) }
                }
                else -> Unit
            }
        }
        return result
    }

    private fun decodeBase64Url(raw: String): String {
        val normalized = raw.replace('-', '+').replace('_', '/')
        val padded = normalized.padEnd((normalized.length + 3) / 4 * 4, '=')
        val bytes = Base64.decode(padded)
        return String(bytes, Charsets.UTF_8)
    }

    private companion object {
        private const val ENCODED_ALPHABET = "_-9876543210abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val DECODED_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private val DECOY_SID_FACTOR = BigInteger.valueOf(0x9E3779B1L)
        private val DECOY_SIZE_FACTOR = BigInteger.valueOf(0x85EBCA6BL)
    }
}
