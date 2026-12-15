package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent

/** JSON parsers shared by CopyManga and HotManga protocol surfaces. */
internal object CopyHotParsers {

    fun parseComments(results: JsonObject): List<CommentItem> =
        results.safeArray("list").orEmpty().mapIndexedNotNull { idx, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val body = HtmlUrlCleaner.cleanText(obj.safeString("comment").ifBlank { obj.safeString("content") })
            if (body.isBlank()) return@mapIndexedNotNull null
            val author = HtmlUrlCleaner.cleanText(
                obj.safeString("user_name").ifBlank { obj.safeString("nickname") },
            ).ifBlank { "匿名" }
            val avatar = obj.safeString("user_avatar")
            val time = obj.safeString("create_at").ifBlank { obj.safeString("datetime_created") }
            val id = obj.safeString("id").ifBlank { obj.safeInt("id")?.toString().orEmpty() }
                .ifBlank { "c-${idx + 1}" }
            CommentItem(
                id = id,
                author = author,
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
            )
        }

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
        return MediaItem(
            siteId = siteId,
            id = pathWord,
            url = "$baseUrl$comicWebPathPrefix/$pathWord",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(name),
            coverUrl = CopyHotApiSupport.stripCoverSize(obj.safeString("cover")),
            views = popular,
            dateLabel = updated,
            author = authors.firstOrNull(),
            tags = tags,
            extra = if (siteId == SiteId.RELAMANHUA) {
                val locked = obj.safeBool("is_lock") || rawObj.safeBool("is_lock")
                mapOf("accessLabel" to if (locked) "阅读受限" else RELA_ACCESS_UNKNOWN)
            } else emptyMap(),
        )
    }

    /**
     * 上游同一份片段有两种形状：推荐/榜单/首页楼层包一层 {"comic": {...}}，普通列表直接是作品对象。
     * 关键字检索的命中结果也可能**不是**作品（例如命中的是作者），这类条目没有 path_word，返回 null。
     */
    fun comicObject(rawObj: JsonObject): JsonObject? =
        (rawObj.safeObject("comic") ?: rawObj).takeIf { it.safeString("path_word").isNotBlank() }

    fun parseComicMetadata(comic: JsonObject): CopyHotApiSupport.ComicMetadata {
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
        val categories = buildList {
            if (!regionLabel.isNullOrBlank()) add(TagRef(slug = regionLabel, label = regionLabel, namespace = "region"))
            if (!statusLabel.isNullOrBlank()) add(TagRef(slug = statusLabel, label = statusLabel, namespace = "status"))
        }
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
            categories = categories,
        )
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
    fun orderChapterImages(chapterObj: JsonObject): List<String> {
        val rawUrls = (chapterObj["contents"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.safeString("url")?.takeIf { it.isNotBlank() }
        }
        if (rawUrls.isEmpty()) return emptyList()
        val wordsArr = chapterObj["words"] as? JsonArray ?: return rawUrls
        if (wordsArr.size != rawUrls.size) return rawUrls
        val indices = wordsArr.mapNotNull { it.safePrimitiveContent()?.toIntOrNull() }
        if (indices.size != rawUrls.size) return rawUrls
        if (indices.toSet().size != rawUrls.size || indices.any { it !in rawUrls.indices }) {
            return rawUrls
        }
        val ordered = MutableList(rawUrls.size) { "" }
        for (i in rawUrls.indices) {
            ordered[indices[i]] = rawUrls[i]
        }
        return ordered.filter { it.isNotBlank() }
    }
}
