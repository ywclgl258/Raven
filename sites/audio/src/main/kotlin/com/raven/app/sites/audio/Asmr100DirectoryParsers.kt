package com.raven.app.sites.audio

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.stringOrNull
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Maps `/api/tags/`, `/api/vas/` and `/api/circles/` arrays into directory entries. */
internal object Asmr100DirectoryParsers {

    fun parseTagsDirectory(array: JsonArray): List<DirectoryEntry> =
        array.directoryEntries { obj, rawName, count ->
            val i18n = obj.safeObject("i18n")
            val zhCn = i18n?.i18nName("zh-cn")
            val zhTw = i18n?.i18nName("zh-tw")
            val jaJp = i18n?.i18nName("ja-jp")
            val enUs = i18n?.i18nName("en-us")
            val primarySlug = rawName ?: zhCn ?: zhTw ?: jaJp ?: enUs ?: return@directoryEntries null
            val title = Asmr100WorkParsers.chooseDisplayLabel(rawName, zhCn, zhTw, jaJp, enUs) ?: primarySlug
            val subtitle = listOfNotNull(jaJp, enUs, rawName)
                .distinctBy { it.lowercase(Locale.ROOT) }
                .filterNot { it.equals(title, ignoreCase = true) }
                .take(2)
                .joinToString(" / ")
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = primarySlug,
                title = title,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$tag:$primarySlug\$"),
                kind = SearchScope.TAG,
                subtitle = subtitle,
                itemCount = count,
            )
        }

    private enum class Authors(val prefix: String, val subtitle: String) {
        VA(Asmr100QueryBuilder.VA_PREFIX, "声优 / CV"),
        CIRCLE(Asmr100QueryBuilder.CIRCLE_PREFIX, "社团");

        fun entry(name: String, count: Int?, url: String) = DirectoryEntry(
            siteId = Asmr100QueryBuilder.SITE_ID,
            id = prefix + name,
            title = name,
            url = url,
            kind = SearchScope.AUTHOR,
            subtitle = subtitle,
            itemCount = count,
        )
    }

    internal fun rustTags(json: String): List<DirectoryEntry>? =
        RustParsers.parseText(30, json, read = tagsFrameReader())?.value

    internal fun decodeRustTagsFrame(frame: ByteArray): List<DirectoryEntry>? =
        RustParsers.decodeFrame(30, frame, read = tagsFrameReader())?.value

    private fun tagsFrameReader(): RustParsers.Frame.() -> Asmr100Response<List<DirectoryEntry>> = asmrResponse {
        buildList {
            while (hasRemaining()) {
                val count = int().takeIf { it >= 0 }
                val slug = text()
                val title = text()
                val subtitle = text()
                add(DirectoryEntry(
                    siteId = Asmr100QueryBuilder.SITE_ID, id = slug, title = title,
                    url = "${Asmr100QueryBuilder.BASE_URL}/works?keyword=${text()}",
                    kind = SearchScope.TAG, subtitle = subtitle, itemCount = count,
                ))
            }
        }
    }

    internal fun authorOpFor(section: String): Int? = when (section) {
        Asmr100QueryBuilder.DIR_VAS -> 2
        Asmr100QueryBuilder.DIR_CIRCLES -> 3
        else -> null
    }

    internal fun decodeRustAuthorsFrame(section: String, frame: ByteArray): List<DirectoryEntry>? {
        val authors = when (section) {
            Asmr100QueryBuilder.DIR_VAS -> Authors.VA
            Asmr100QueryBuilder.DIR_CIRCLES -> Authors.CIRCLE
            else -> return null
        }
        val op = if (authors == Authors.CIRCLE) 3 else 2
        return RustParsers.decodeFrame(op, frame, read = authorsFrameReader(authors))?.value
    }

    internal fun rustAuthors(section: String, json: String): List<DirectoryEntry>? {
        val authors = when (section) {
            Asmr100QueryBuilder.DIR_VAS -> Authors.VA
            Asmr100QueryBuilder.DIR_CIRCLES -> Authors.CIRCLE
            else -> return null
        }
        return RustParsers.authors(json, authors == Authors.CIRCLE, read = authorsFrameReader(authors))?.value
    }

    private fun authorsFrameReader(authors: Authors): RustParsers.Frame.() -> Asmr100Response<List<DirectoryEntry>> =
        asmrResponse {
            buildList {
                while (hasRemaining()) {
                    val count = int().takeIf { it >= 0 }
                    val name = text()
                    val url = "${Asmr100QueryBuilder.BASE_URL}/works?keyword=${text()}"
                    add(authors.entry(name, count, url))
                }
            }
        }

    fun parseVasDirectory(array: JsonArray): List<DirectoryEntry> =
        array.authors(Authors.VA)

    fun parseCirclesDirectory(array: JsonArray): List<DirectoryEntry> =
        array.authors(Authors.CIRCLE)

    private fun JsonArray.authors(authors: Authors) =
        directoryEntries { _, name, count ->
            if (name == null) return@directoryEntries null
            val token = "\$${authors.prefix}$name\$"
            authors.entry(name, count, Asmr100QueryBuilder.directoryWorkUrl(token))
        }

    private inline fun JsonArray.directoryEntries(
        entry: (JsonObject, String?, Int?) -> DirectoryEntry?,
    ): List<DirectoryEntry> = mapNotNull { node ->
        val obj = node as? JsonObject ?: return@mapNotNull null
        val name = obj.stringOrNull("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotEmpty() }
        val item = entry(obj, name, obj.safeInt("count")?.takeIf { it >= 0 }) ?: return@mapNotNull null
        item to item.title.lowercase(Locale.ROOT)
    }.sortedWith(
        compareByDescending<Pair<DirectoryEntry, String>> { it.first.itemCount ?: 0 }.thenBy { it.second },
    ).map { it.first }
}
