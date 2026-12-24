package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safePrimitiveContent
import com.raven.app.core.sitespi.safeString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Keep a native rejection distinct from a failed frame decode until RustParsers has consumed it. */
internal class ComicResponse<out T>(val value: T?) {
    companion object {
        fun rejected(operation: Int): ComicResponse<Nothing> {
            check(!RustContract.legacyViolation()) { "Invalid comic response for operation $operation" }
            return ComicResponse(null)
        }
    }
}

/** JSON parsers shared by CopyManga and HotManga protocol surfaces. */
internal object CopyHotParsers {

    fun parseComicSummary(
        rawObj: JsonObject,
        siteId: SiteId,
        baseUrl: String,
        comicWebPathPrefix: String = "/comic",
    ): MediaItem? {
        val obj = comicObject(rawObj) ?: return null
        val name = obj.safeString("name").takeIf { it.isNotBlank() } ?: return null
        val pathWord = obj.safeString("path_word")
        val authors = obj.safeArray("author").orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val aName = a.safeString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val aId = a.safeString("path_word").ifBlank { aName }
            AuthorRef(id = aId, name = aName)
        }
        val tags = parseComicTags(obj)
        val popular = obj.safeLong("popular")?.takeIf { it > 0 }
        val updated = obj.safeString("datetime_updated").takeIf { it.isNotBlank() }
        return summary(
            obj.safeString("cover"), obj.safeBool("is_lock") || rawObj.safeBool("is_lock"),
            siteId, baseUrl, comicWebPathPrefix, pathWord, name, updated,
            authors.firstOrNull(), tags, popular, rankChange(rawObj),
        )
    }

    /** Only public catalog columns are projected. No session or access data is encoded. */
    fun nativeSummaries(
        rows: JsonArray,
        siteId: SiteId,
        baseUrl: String,
        prefix: String = "/comic",
    ): List<MediaItem>? = RustParsers.parseText(376, rows.toString()) {
        buildList {
            while (hasRemaining()) {
                val locked = flag()
                add(readSummary(siteId, baseUrl, prefix, text(), locked))
            }
        }
    }

    private fun RustParsers.Frame.checkStatus(siteId: SiteId, code: Int) {
        if (code != 200) {
            CopyHotApiSupport.parseApiErrorOrNull(code, text(), siteId)?.let { throw it }
        }
    }

    fun nativeHome(body: String, descriptor: SiteDescriptor): CopyHomeRows? {
        val hot = descriptor.id == SiteId.RELAMANHUA
        val operation = if (hot) 330 else 329
        return RustParsers.parseText(operation, body.ifEmpty { " " }) {
            val code = int()
            if (code == -1 && !hasRemaining()) return@parseText ComicResponse.rejected(operation)
            checkStatus(descriptor.id, code)
            fun shelf() = List(count(11 * Int.SIZE_BYTES)) { publicRow(descriptor.id, descriptor.baseUrl) }
            val rows = CopyHomeRows(shelf(), shelf(), shelf(), shelf(), shelf())
            val result = if (!hot && hasRemaining()) {
                rows.copy(newestCount = int().also { require(it > rows.newest.size) })
            } else {
                rows
            }
            ComicResponse(result)
        }?.value
    }

    private fun RustParsers.Frame.publicRow(siteId: SiteId, baseUrl: String): MediaItem {
        val hot = siteId == SiteId.RELAMANHUA
        val locked = hot && flag()
        val prefix = if (hot) RelamanhuaSitePlugin.WEB_COMIC_PREFIX else "/comic"
        return readSummary(siteId, baseUrl, prefix, text(), locked)
    }

    fun nativeFeed(body: String, baseUrl: String, siteId: SiteId = SiteId.MANGACOPY): CopyFeedRows? =
        RustParsers.parseText(if (siteId == SiteId.RELAMANHUA) 328 else 398, body.ifEmpty { " " }) {
            val code = int()
            if (code == -1 && !hasRemaining()) {
                check(!RustContract.legacyViolation()) { "Invalid comic feed response" }
                return@parseText ComicResponse(null)
            }
            checkStatus(siteId, code)

            val total = if (flag()) int() else null
            val offset = if (flag()) int() else null
            val rowCount = int().also { require(it >= 0) }
            val items = buildList {
                while (hasRemaining()) {
                    require(size < rowCount)
                    add(publicRow(siteId, baseUrl))
                }
            }
            ComicResponse(CopyFeedRows(items, rowCount, total, offset))
        }?.value

    private fun RustParsers.Frame.readSummary(
        siteId: SiteId, baseUrl: String, prefix: String, cover: String, locked: Boolean,
    ): MediaItem {
        val path = text()
        val name = text()
        val updated = text().ifEmpty { null }
        val authorId = text()
        val authorName = text()
        val badge = text()
        val direction = text()
        val views = long().takeIf { it > 0L }
        val author = if (authorName.isBlank()) null else AuthorRef(id = authorId, name = authorName)
        val change = if (badge.isBlank()) null else badge to direction
        return summary(cover, locked, siteId, baseUrl, prefix, path, name, updated, author, readTags(), views, change)
    }

    private fun summary(
        cover: String, locked: Boolean, siteId: SiteId, baseUrl: String, comicWebPathPrefix: String,
        pathWord: String, name: String, updated: String?, author: AuthorRef?, tags: List<TagRef>,
        popular: Long?, change: Pair<String, String>?,
    ): MediaItem {
        return MediaItem(
            siteId = siteId,
            id = pathWord,
            url = "$baseUrl$comicWebPathPrefix/$pathWord",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(name),
            coverUrl = CopyHotApiSupport.stripCoverSize(cover),
            views = popular,
            dateLabel = updated,
            author = author,
            tags = tags,
            extra = buildMap {
                if (siteId == SiteId.RELAMANHUA) {
                    put("accessLabel", if (locked) "阅读受限" else RELA_ACCESS_UNKNOWN)
                }
                change?.let { (badge, direction) ->
                    put("badge", badge)
                    put("filter.榜单变化", direction)
                }
            },
        )
    }

    /**
     * 上游同一份片段有两种形状：推荐/榜单/首页楼层包一层 {"comic": {...}}，普通列表直接是作品对象。
     * 关键字检索的命中结果也可能**不是**作品（例如命中的是作者），这类条目没有 path_word，返回 null。
     */
    fun comicObject(rawObj: JsonObject): JsonObject? =
        (rawObj.safeObject("comic") ?: rawObj).takeIf { it.safeString("path_word").isNotBlank() }

    private fun rankChange(row: JsonObject): Pair<String, String>? {
        val now = row.safeInt("sort")?.takeIf { it > 0 } ?: return null
        val previous = row.safeInt("sort_last")?.takeIf { it >= 0 } ?: return null
        if (previous == 0) return "新上榜" to "新上榜"
        return when {
            previous > now -> "↑ ${previous - now} 位" to "上升"
            previous < now -> "↓ ${now - previous} 位" to "下降"
            else -> "持平" to "持平"
        }
    }

    fun parseComicMetadata(comic: JsonObject): CopyHotApiSupport.ComicMetadata {
        nativeMetadata(comic)?.let { return it }
        val authors = comic.safeArray("author").orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val aName = a.safeString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val aId = a.safeString("path_word").ifBlank { aName }
            AuthorRef(id = aId, name = HtmlUrlCleaner.cleanText(aName))
        }
        val tags = parseComicTags(comic)

        val statusLabel = comic.safeObject("status")?.safeString("display")?.takeIf { it.isNotBlank() }
        val regionLabel = comic.safeObject("region")?.safeString("display")?.takeIf { it.isNotBlank() }
        val restrictLabel = comic.safeObject("restrict")?.safeString("display")?.takeIf { it.isNotBlank() }
        val alias = comic.safeString("alias").takeIf { it.isNotBlank() }
        val brief = HtmlUrlCleaner.cleanText(comic.safeString("brief"))
        val metaLine = listOfNotNull(regionLabel, statusLabel, restrictLabel).joinToString(" · ")
        val description = buildString {
            if (metaLine.isNotEmpty()) append(metaLine)
            if (!alias.isNullOrBlank()) {
                if (isNotEmpty()) append("\n")
                append("别名：").append(HtmlUrlCleaner.cleanText(alias))
            }
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
        val comicUuid = comic.safeString("uuid").takeIf { it.isNotBlank() }
        val lastChapterName = comic.safeObject("last_chapter")?.safeString("name")?.takeIf { it.isNotBlank() }
        return CopyHotApiSupport.ComicMetadata(
            authors = authors,
            tags = tags,
            description = description,
            statusLabel = statusLabel,
            popular = comic.safeLong("popular")?.takeIf { it > 0 },
            updatedAt = comic.safeString("datetime_updated").takeIf { it.isNotBlank() },
            comicUuid = comicUuid,
            regionLabel = regionLabel,
            lastChapterName = lastChapterName,
            categories = categories(regionLabel, statusLabel),
        )
    }

    internal fun nativeMetadata(comic: JsonObject): CopyHotApiSupport.ComicMetadata? =
        RustParsers.parseText(381, comic.toString()) {
            val description = text()
            val region = text().ifEmpty { null }
            val status = text().ifEmpty { null }
            val updated = text().ifEmpty { null }
            val uuid = text().ifEmpty { null }
            val last = text().ifEmpty { null }
            val views = long().takeIf { it > 0 }
            val authors = buildList {
                repeat(int().also { require(it >= 0) }) {
                    add(AuthorRef(id = text(), name = HtmlUrlCleaner.cleanText(text())))
                }
            }
            CopyHotApiSupport.ComicMetadata(
                authors = authors, tags = readTags(), description = description, statusLabel = status,
                popular = views, updatedAt = updated, comicUuid = uuid, regionLabel = region,
                lastChapterName = last, categories = categories(region, status),
            )
        }

    private fun categories(region: String?, status: String?): List<TagRef> = buildList {
        if (!region.isNullOrBlank()) add(TagRef(slug = region, label = region, namespace = "region"))
        if (!status.isNullOrBlank()) add(TagRef(slug = status, label = status, namespace = "status"))
    }

    private fun RustParsers.Frame.readTags(): List<TagRef> = buildList {
        repeat(count(2 * Int.SIZE_BYTES)) {
            add(TagRef(slug = text(), label = HtmlUrlCleaner.cleanText(text())))
        }
    }

    private val COMIC_TAG_FIELDS = listOf("theme", "females", "males")

    private fun parseComicTags(comic: JsonObject): List<TagRef> = buildList {
        for (field in COMIC_TAG_FIELDS) {
            comic.safeArray(field).orEmpty().forEach { element ->
                val tag = element as? JsonObject ?: return@forEach
                val name = tag.safeString("name").takeIf { it.isNotBlank() } ?: return@forEach
                val slug = tag.safeString("path_word").ifBlank { name }
                add(TagRef(slug = slug, label = HtmlUrlCleaner.cleanText(name)))
            }
        }
    }.distinctBy { it.slug }

    /**
     * Extracts chapter image URLs and restores real page order when the API provides
     * a valid `words` index permutation (used by CopyManga `/chapter2/`).
     */
    fun orderChapterImages(chapterObj: JsonObject): List<String> =
        checkNotNull(
            RustParsers.parseText(302, chapterObj.toString()) { List(count(Int.SIZE_BYTES)) { text() } },
        ) { "Rust Copy chapter image order parser (op 302) unavailable" }
}
