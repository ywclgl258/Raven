package com.raven.app.sites.novel

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.sites.novel.CopynovelModels.CopyContentEntry
import com.raven.app.sites.novel.CopynovelModels.CopyVolumeDetail
import com.raven.app.sites.novel.CopynovelModels.CopyVolumeSummary
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBool

internal object CopynovelParsers {

    fun parseBookSummary(raw: JsonObject): MediaItem? {
        val obj = raw.safeObject("book") ?: raw
        val pathWord = obj.safeString("path_word").takeIf { it.isNotEmpty() } ?: return null
        val name = HtmlUrlCleaner.cleanText(obj.safeString("name")).takeIf { it.isNotEmpty() } ?: return null
        val authors = parseTagList(obj, "author")
        val tags = parseTagList(obj, "theme")
        return MediaItem(
            siteId = SiteId.COPYNOVEL,
            id = pathWord,
            url = "${CopynovelDescriptor.BASE_URL}/book/$pathWord",
            kind = MediaKind.NOVEL,
            title = name,
            coverUrl = CopyAppProtocol.stripCoverSize(obj.safeString("cover")),
            views = obj.safeLong("popular")?.takeIf { it > 0 },
            dateLabel = obj.safeString("datetime_updated").takeIf { it.isNotEmpty() },
            author = authors.firstOrNull()?.let { AuthorRef(id = it.slug, name = it.label) },
            tags = tags,
            extra = obj.safeString("brief").takeIf { it.isNotEmpty() }?.let { mapOf("summary" to it) }.orEmpty(),
        )
    }

    fun parseNovelDetail(pathWord: String, detailResults: JsonObject, volumesResults: JsonObject): NovelDetail {
        val book = detailResults.safeObject("book") ?: detailResults
        val title = HtmlUrlCleaner.cleanText(book.safeString("name")).ifBlank { "轻小说 $pathWord" }
        val cover = CopyAppProtocol.stripCoverSize(book.safeString("cover"))
        val authors = parseTagList(book, "author").map { AuthorRef(id = it.slug, name = it.label) }
        val tags = (parseTagList(book, "theme") + parseTagList(book, "parodies")).distinctBy { it.slug }
        val statusLabel = book.safeObject("status")?.safeString("display").orEmpty()
        val regionLabel = book.safeObject("region")?.safeString("display").orEmpty()
        val brief = book.safeString("brief")
        val volumes = volumesResults.safeArray("list").orEmpty().mapNotNull { el ->
            val volObj = el as? JsonObject ?: return@mapNotNull null
            val vol = parseVolumeSummary(volObj) ?: return@mapNotNull null
            NovelVolume(
                id = vol.id,
                title = vol.name,
                detailUrl = "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${vol.id}",
                lazyChapters = vol.contents.isEmpty(),
                chapters = if (vol.contents.isNotEmpty()) CopynovelModels.buildVolumeChapters(pathWord, vol) else emptyList(),
            )
        }
        val item = MediaItem(
            siteId = SiteId.COPYNOVEL,
            id = pathWord,
            url = "${CopynovelDescriptor.BASE_URL}/book/$pathWord",
            kind = MediaKind.NOVEL,
            title = title,
            coverUrl = cover,
            pageCount = volumes.sumOf { it.chapters.size }.takeIf { it > 0 },
            views = book.safeLong("popular")?.takeIf { it > 0 },
            dateLabel = book.safeString("datetime_updated").takeIf { it.isNotEmpty() },
            author = authors.firstOrNull(),
            tags = tags,
        )
        return NovelDetail(
            item = item,
            description = brief,
            statusLabel = statusLabel,
            imprint = regionLabel,
            authors = authors,
            tags = tags,
            volumes = volumes,
        )
    }

    fun parseVolumeDetail(fallbackPathWord: String, results: JsonObject): CopyVolumeDetail {
        val book = results.safeObject("book")
        val volObj = results.safeObject("volume")
            ?: throw SiteException.ParseError("轻小说分卷数据为空", siteId = SiteId.COPYNOVEL)
        val volume = parseVolumeSummary(volObj)
            ?: throw SiteException.ParseError("轻小说分卷编号缺失", siteId = SiteId.COPYNOVEL)
        return CopyVolumeDetail(
            bookPathWord = book?.safeString("path_word")?.takeIf { it.isNotEmpty() } ?: fallbackPathWord,
            bookName = book?.safeString("name").orEmpty(),
            volume = volume,
            txtAddr = volObj.safeString("txt_addr"),
            txtEncoding = volObj.safeString("txt_encoding"),
            isLocked = results.safeBool("is_lock"),
            isLoggedIn = results.safeBool("is_login"),
            isMobileBound = results.safeBool("is_mobile_bind"),
            isVip = results.safeBool("is_vip"),
        )
    }

    suspend fun buildChapterContent(
        pathWord: String,
        detail: CopyVolumeDetail,
        targetEntryIndex: Int?,
        openLast: Boolean,
        decodedTextProvider: suspend () -> String,
    ): NovelChapterContent = buildChapterContentFromLines(
        pathWord = pathWord,
        detail = detail,
        targetEntryIndex = targetEntryIndex,
        openLast = openLast,
    ) {
        CopynovelTextDecoder.splitLinesPreservingEmpty(decodedTextProvider())
    }

    suspend fun buildChapterContentFromLines(
        pathWord: String,
        detail: CopyVolumeDetail,
        targetEntryIndex: Int?,
        openLast: Boolean,
        decodedLinesProvider: suspend () -> List<String>,
    ): NovelChapterContent {
        val grouped = CopynovelModels.groupVolumeEntries(detail.volume)
        if (grouped.isEmpty()) throw SiteException.ParseError("该卷暂无可阅读章节", siteId = SiteId.COPYNOVEL)
        val groupIdx = when {
            openLast -> grouped.lastIndex
            targetEntryIndex != null -> CopynovelModels.findGroupIndex(grouped, targetEntryIndex)
            else -> 0
        }
        val target = grouped[groupIdx]
        val blocks: List<NovelContentBlock> = if (target.isImageGroup) {
            target.imageUrls.map { NovelContentBlock.Image(url = it, referer = "${CopynovelDescriptor.BASE_URL}/") }
        } else {
            val textEntry = target.textEntry
                ?: throw SiteException.ParseError("章节条目缺少正文信息（条目 ${target.entryIndex}）", siteId = SiteId.COPYNOVEL)
            val lines = decodedLinesProvider()
            if (textEntry.startLines < 0 || textEntry.endLines < textEntry.startLines || textEntry.endLines > lines.size) {
                throw SiteException.ParseError("正文目录行号超出范围（条目 ${target.entryIndex}）", siteId = SiteId.COPYNOVEL)
            }
            lines.subList(textEntry.startLines, textEntry.endLines)
                .map { CopynovelTextDecoder.decodeCharacterReferences(it) }
                .filter { it.isNotBlank() }
                .map { NovelContentBlock.Paragraph(it) }
        }
        val prevUrl = if (groupIdx > 0) {
            "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${grouped[groupIdx - 1].chapterId}"
        } else {
            detail.volume.prevId?.let { "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/$it-last" }
        }
        val nextUrl = if (groupIdx < grouped.lastIndex) {
            "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${grouped[groupIdx + 1].chapterId}"
        } else {
            detail.volume.nextId?.let { "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/$it" }
        }
        return NovelChapterContent(
            siteId = SiteId.COPYNOVEL,
            novelId = pathWord,
            chapterId = target.chapterId,
            title = target.title,
            url = "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${target.chapterId}",
            blocks = blocks,
            prevChapterUrl = prevUrl,
            nextChapterUrl = nextUrl,
        )
    }

    private fun parseVolumeSummary(obj: JsonObject): CopyVolumeSummary? {
        val id = obj.safeString("id").takeIf { it.isNotEmpty() } ?: return null
        val name = HtmlUrlCleaner.cleanText(obj.safeString("name")).ifBlank { "第 $id 卷" }
        val contents = obj.safeArray("contents").orEmpty().map { el ->
            val c = el as? JsonObject ?: return@map CopyContentEntry("", 0)
            CopyContentEntry(
                name = HtmlUrlCleaner.cleanText(c.safeString("name")),
                contentType = c.safeInt("content_type", 0) ?: 0,
                content = c.safeString("content").takeIf { it.isNotEmpty() },
                startLines = c.safeInt("start_lines", -1) ?: -1,
                endLines = c.safeInt("end_lines", -1) ?: -1,
            )
        }
        return CopyVolumeSummary(
            id = id,
            name = name,
            prevId = obj.safeString("prev").takeIf { it.isNotEmpty() },
            nextId = obj.safeString("next").takeIf { it.isNotEmpty() },
            contents = contents,
        )
    }

    private fun parseTagList(obj: JsonObject, key: String): List<TagRef> =
        obj.safeArray(key).orEmpty().mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val name = HtmlUrlCleaner.cleanText(item.safeString("name")).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val slug = item.safeString("path_word").ifBlank { name }
            TagRef(slug = slug, label = name)
        }.distinctBy { it.slug }
}
