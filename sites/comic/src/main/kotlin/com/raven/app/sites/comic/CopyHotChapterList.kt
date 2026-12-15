package com.raven.app.sites.comic

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.sites.comic.CopyHotApiSupport.ChapterEntry
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray

private const val CHAPTER_PAGE_SIZE = 100
private const val MAX_CHAPTER_PAGES = 50

internal suspend fun loadCopyHotChapters(
    descriptor: SiteDescriptor,
    groups: JsonObject?,
    fetchPage: suspend (groupPath: String, offset: Int, limit: Int) -> JsonObject,
): List<ChapterEntry> {
    val groupPairs = groups?.values.orEmpty().mapNotNull { element ->
        val group = element as? JsonObject ?: return@mapNotNull null
        val path = group.safeString("path_word").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        path to group.safeString("name")
    }.ifEmpty { listOf("default" to "") }

    val chapters = linkedMapOf<String, ChapterEntry>()
    var complete = true
    for ((path, name) in groupPairs) {
        val finished = readChapterGroup(path, name, chapters) { offset ->
            fetchPage(path, offset, CHAPTER_PAGE_SIZE)
        }
        if (!finished) complete = false
    }
    // The site answered but stopped mid-list: callers must retry instead of treating it as "no updates".
    if (!complete) {
        throw SiteException.TruncatedCatalog(
            "${descriptor.displayName}章节目录未能完整加载，请重试",
            siteId = descriptor.id,
        )
    }
    return chapters.values.toList()
}

private suspend fun readChapterGroup(
    groupPath: String,
    groupName: String,
    chapters: MutableMap<String, ChapterEntry>,
    fetchPage: suspend (offset: Int) -> JsonObject,
): Boolean {
    var offset = 0
    var expectedTotal: Int? = null
    // Groups may legitimately overlap. Only lack of progress within this group signals a repeated page.
    val groupIds = hashSetOf<String>()
    repeat(MAX_CHAPTER_PAGES) {
        val page = fetchPage(offset)
        val rows = page.safeArray("list") ?: return false
        val total = page.safeInt("total")
        if (total != null && total >= 0) expectedTotal = maxOf(expectedTotal ?: 0, total)
        val entries = rows.mapNotNull { (it as? JsonObject)?.toChapter(groupPath, groupName) }
        if (rows.isNotEmpty() && !groupIds.addAll(entries.map { it.uuid })) return false
        entries.forEach { chapters.putIfAbsent(it.uuid, it) }
        offset += rows.size
        // Some servers cap the requested page size or drop the total on later pages.
        if (expectedTotal?.let { offset >= it } ?: (rows.size < CHAPTER_PAGE_SIZE)) return true
        if (rows.isEmpty()) return false
    }
    return false
}

private fun JsonObject.toChapter(groupPath: String, groupName: String): ChapterEntry? {
    val uuid = safeString("uuid").takeIf { it.isNotBlank() } ?: return null
    return ChapterEntry(
        uuid = uuid,
        name = safeString("name").ifBlank { uuid },
        groupPathWord = groupPath,
        groupName = groupName,
        datetimeCreated = safeString("datetime_created").takeIf { it.isNotBlank() },
    )
}
