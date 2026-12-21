package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.sites.comic.CopyHotApiSupport.ChapterEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeBool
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
    val groupPairs = groups?.values.orEmpty().map { element ->
        val group = element as? JsonObject ?: throw descriptor.incompleteChapterList()
        val path = group.safeString("path_word").ifBlank { throw descriptor.incompleteChapterList() }
        path to group.safeString("name")
    }.ifEmpty { listOf("default" to "") }

    val chapters = linkedMapOf<String, ChapterEntry>()
    for ((path, name) in groupPairs) {
        val finished = readChapterGroup(path, name, chapters) { offset ->
            fetchPage(path, offset, CHAPTER_PAGE_SIZE)
        }
        if (!finished) throw descriptor.incompleteChapterList()
    }
    return chapters.values.toList()
}

private fun SiteDescriptor.incompleteChapterList() =
    SiteException.TruncatedCatalog("${displayName}章节目录未能完整加载，请重试", siteId = id)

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
        if (page.safeInt("offset")?.let { it != offset } == true) return false
        val rows = page.safeArray("list") ?: return false
        val total = page.safeInt("total")
        val batch = nativeChapterPage(rows, groupPath, groupName, offset, expectedTotal, total)
        if (batch != null) {
            expectedTotal = batch.total
        } else if (total != null && total >= 0) {
            expectedTotal = maxOf(expectedTotal ?: 0, total)
        }
        val entries = batch?.entries ?: rows.map { (it as? JsonObject)?.toChapter(groupPath, groupName) ?: return false }
        if (rows.isNotEmpty() && !groupIds.addAll(entries.map { it.uuid })) return false
        entries.forEach { chapters.putIfAbsent(it.uuid, it) }
        offset = batch?.nextOffset ?: (offset + rows.size)
        // Some servers cap the requested page size or drop the total on later pages.
        if (batch?.complete ?: expectedTotal?.let { offset >= it } ?: (rows.size < CHAPTER_PAGE_SIZE)) return true
        if (rows.isEmpty()) return false
    }
    return false
}

internal class CopyChapterPage(
    val total: Int?,
    val nextOffset: Int,
    val complete: Boolean,
    val entries: List<ChapterEntry>,
)

internal fun nativeChapterPage(
    rows: JsonArray, groupPath: String, groupName: String, offset: Int, previousTotal: Int?, total: Int?,
): CopyChapterPage? = RustParsers.request(377, {
    int(offset)
    int(CHAPTER_PAGE_SIZE)
    int(previousTotal ?: -1)
    int(total ?: -1)
    int(rows.size)
    rows.forEach { value ->
        val row = value as? JsonObject
        text(row?.safeString("uuid").orEmpty())
        text(row?.safeString("name").orEmpty())
        text(row?.safeString("datetime_created").orEmpty())
    }
}) {
    val expected = int().takeIf { it >= 0 }
    val next = int().also { require(it.toLong() == offset.toLong() + rows.size) }
    val complete = flag()
    val entries = buildList {
        while (hasRemaining()) {
            val row = requireNotNull(rows[int().also { require(it in rows.indices) }] as? JsonObject)
            val id = text().also { require(it.isNotBlank() && it == row.safeString("uuid")) }
            add(
                ChapterEntry(
                    uuid = id, name = text(), groupPathWord = groupPath, groupName = groupName,
                    datetimeCreated = text().ifEmpty { null }, locked = row.safeBool("is_lock"),
                ),
            )
        }
    }
    CopyChapterPage(expected, next, complete, entries)
}

private fun JsonObject.toChapter(groupPath: String, groupName: String): ChapterEntry? {
    val uuid = safeString("uuid").takeIf { it.isNotBlank() } ?: return null
    return ChapterEntry(
        uuid = uuid,
        name = safeString("name").ifBlank { uuid },
        groupPathWord = groupPath,
        groupName = groupName,
        datetimeCreated = safeString("datetime_created").takeIf { it.isNotBlank() },
        locked = safeBool("is_lock"),
    )
}
