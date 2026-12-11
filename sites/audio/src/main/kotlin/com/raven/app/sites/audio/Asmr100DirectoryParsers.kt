package com.raven.app.sites.audio

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import com.raven.app.core.sitespi.stringOrNull
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject

/** Maps `/api/tags/`, `/api/vas/` and `/api/circles/` arrays into directory entries. */
internal object Asmr100DirectoryParsers {

    fun parseTagsDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val rawName = obj.stringOrNull("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
            val i18n = obj.safeObject("i18n")
            val zhCn = i18n?.i18nName("zh-cn")
            val zhTw = i18n?.i18nName("zh-tw")
            val jaJp = i18n?.i18nName("ja-jp")
            val enUs = i18n?.i18nName("en-us")
            val primarySlug = rawName ?: zhCn ?: zhTw ?: jaJp ?: enUs ?: return@mapNotNull null
            val title = Asmr100WorkParsers.chooseDisplayLabel(rawName, zhCn, zhTw, jaJp, enUs) ?: primarySlug
            val count = obj.safeInt("count")?.takeIf { it >= 0 }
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
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

    fun parseVasDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val name = obj.stringOrNull("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val count = obj.safeInt("count")?.takeIf { it >= 0 }
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = "${Asmr100QueryBuilder.VA_PREFIX}$name",
                title = name,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$va:$name\$"),
                kind = SearchScope.AUTHOR,
                subtitle = "声优 / CV",
                itemCount = count,
            )
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

    fun parseCirclesDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val name = obj.stringOrNull("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val count = obj.safeInt("count")?.takeIf { it >= 0 }
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = "${Asmr100QueryBuilder.CIRCLE_PREFIX}$name",
                title = name,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$circle:$name\$"),
                kind = SearchScope.AUTHOR,
                subtitle = "社团",
                itemCount = count,
            )
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
}
