package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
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
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.sites.novel.CopynovelModels.CopyContentEntry
import com.raven.app.sites.novel.CopynovelModels.CopyVolumeDetail
import com.raven.app.sites.novel.CopynovelModels.CopyVolumeSummary
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBool

internal object CopynovelParsers {

    private fun RustParsers.Frame.readTags(): List<TagRef> = buildList {
        val seen = hashSetOf<String>()
        repeat(count(2 * Int.SIZE_BYTES)) {
            val path = text()
            val label = HtmlUrlCleaner.cleanText(text())
            val slug = path.ifBlank { label }
            if (label.isNotEmpty() && seen.add(slug)) add(TagRef(slug, label))
        }
    }

    fun rustBooks(body: String, page: Int, requestedOffset: Long, title: String): FeedPage? =
        RustParsers.parseText(361, body) {
            val total = int()
            val offset = int().takeIf { it >= 0 }?.toLong() ?: requestedOffset
            val items = buildList {
                while (hasRemaining()) {
                    val path = text()
                    val name = HtmlUrlCleaner.cleanText(text())
                    val cover = text()
                    val date = text()
                    val summary = text()
                    val views = long()
                    val author = readTags().firstOrNull()
                    val tags = readTags()
                    if (name.isNotEmpty()) add(MediaItem(
                        siteId = SiteId.COPYNOVEL,
                        id = path,
                        url = "${CopynovelDescriptor.BASE_URL}/book/$path",
                        kind = MediaKind.NOVEL,
                        title = name,
                        coverUrl = CopyAppProtocol.stripCoverSize(cover),
                        views = views.takeIf { it > 0 },
                        dateLabel = date.ifEmpty { null },
                        author = author?.let { AuthorRef(id = it.slug, name = it.label) },
                        tags = tags,
                        extra = if (summary.isEmpty()) emptyMap() else mapOf("summary" to summary),
                    ))
                }
            }
            offsetFeedPage(items, page, offset, total, title)
        }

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

    private data class BookDetails(
        val title: String, val cover: String, val brief: String, val date: String, val views: Long,
        val status: String, val region: String, val authors: List<TagRef>, val tags: List<TagRef>,
        val volumes: List<CopyVolumeSummary>,
    )

    private fun RustParsers.Frame.readVolume(): CopyVolumeSummary {
        val id = text().also { require(it.isNotEmpty()) }
        return CopyVolumeSummary(
            id = id, name = HtmlUrlCleaner.cleanText(text()).ifBlank { "第 $id 卷" },
            prevId = text().ifEmpty { null }, nextId = text().ifEmpty { null },
            contents = List(count(5 * Int.SIZE_BYTES)) {
                CopyContentEntry(HtmlUrlCleaner.cleanText(text()), int(), text().ifEmpty { null }, int(), int())
            },
        )
    }

    private fun readBook(book: JsonObject, rows: JsonArray): BookDetails =
        RustParsers.request(379, {
            text(book.toString())
            text(rows.toString())
        }) {
            BookDetails(
                title = text(), cover = text(), brief = text(), date = text(), views = long(),
                status = text(), region = text(), authors = readTags(),
                tags = (readTags() + readTags()).distinctBy { it.slug },
                volumes = buildList { while (hasRemaining()) add(readVolume()) },
            )
        } ?: BookDetails(
            title = book.safeString("name"), cover = book.safeString("cover"),
            brief = book.safeString("brief"), date = book.safeString("datetime_updated"),
            views = book.safeLong("popular") ?: 0, status = book.safeObject("status")?.safeString("display").orEmpty(),
            region = book.safeObject("region")?.safeString("display").orEmpty(),
            authors = parseTagList(book, "author"),
            tags = (parseTagList(book, "theme") + parseTagList(book, "parodies")).distinctBy { it.slug },
            volumes = rows.mapNotNull { (it as? JsonObject)?.let(::parseVolumeSummary) },
        )

    fun parseNovelDetail(pathWord: String, detailResults: JsonObject, volumesResults: JsonObject): NovelDetail {
        val rows = volumesResults.safeArray("list") ?: JsonArray(emptyList())
        val book = readBook(detailResults.safeObject("book") ?: detailResults, rows)
        // Same non-empty-id filter as the native volume decoder, so indices align row-for-row.
        val rawVolumes = rows.filterIsInstance<JsonObject>().filter { it.safeString("id").isNotEmpty() }
        val authors = book.authors.map { AuthorRef(id = it.slug, name = it.label) }
        val volumes = book.volumes.mapIndexed { index, vol ->
            val volumeJson = rawVolumes.getOrNull(index)?.toString()
            NovelVolume(
                id = vol.id,
                title = vol.name,
                detailUrl = "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${vol.id}",
                lazyChapters = vol.contents.isEmpty(),
                chapters = if (vol.contents.isNotEmpty()) {
                    CopynovelModels.buildVolumeChapters(pathWord, vol, volumeJson)
                } else {
                    emptyList()
                },
            )
        }
        val item = MediaItem(
            siteId = SiteId.COPYNOVEL,
            id = pathWord,
            url = "${CopynovelDescriptor.BASE_URL}/book/$pathWord",
            kind = MediaKind.NOVEL,
            title = HtmlUrlCleaner.cleanText(book.title).ifBlank { "轻小说 $pathWord" },
            coverUrl = CopyAppProtocol.stripCoverSize(book.cover),
            pageCount = volumes.sumOf { it.chapters.size }.takeIf { it > 0 },
            views = book.views.takeIf { it > 0 },
            dateLabel = book.date.ifEmpty { null },
            author = authors.firstOrNull(),
            tags = book.tags,
        )
        return NovelDetail(
            item = item,
            description = book.brief,
            statusLabel = book.status,
            imprint = book.region,
            authors = authors,
            tags = book.tags,
            volumes = volumes,
        )
    }

    fun parseVolumeDetail(fallbackPathWord: String, results: JsonObject): CopyVolumeDetail {
        val book = results.safeObject("book")
        val volObj = results.safeObject("volume")
            ?: throw SiteException.ParseError("轻小说分卷数据为空", siteId = SiteId.COPYNOVEL)
        val fields = JsonObject(volObj.filterKeys { it != "txt_addr" })
        val native = RustParsers.parseText(322, fields.toString()) { readVolume() }
        val volume = native ?: parseVolumeSummary(volObj)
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
            volumeJson = fields.toString(),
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
        val (target, previous, next) =
            CopynovelModels.selectChapter(detail.volume, targetEntryIndex, openLast, detail.volumeJson)
        val blocks: List<NovelContentBlock> = if (target.isImageGroup) {
            target.imageUrls.map { NovelContentBlock.Image(url = it, referer = "${CopynovelDescriptor.BASE_URL}/") }
        } else {
            val textEntry = target.textEntry
                ?: throw SiteException.ParseError("章节条目缺少正文信息（条目 ${target.entryIndex}）", siteId = SiteId.COPYNOVEL)
            val lines = decodedLinesProvider()
            if (textEntry.startLines < 0 || textEntry.endLines < textEntry.startLines || textEntry.endLines > lines.size) {
                throw SiteException.ParseError("正文目录行号超出范围（条目 ${target.entryIndex}）", siteId = SiteId.COPYNOVEL)
            }
            val chapter = lines.subList(textEntry.startLines, textEntry.endLines)
            RustParsers.request(301, { strings(chapter) }) {
                buildList { while (hasRemaining()) add(NovelContentBlock.Paragraph(text())) }
            } ?: chapter
                .map { CopynovelTextDecoder.decodeCharacterReferences(it) }
                .filter { it.isNotBlank() }
                .map { NovelContentBlock.Paragraph(it) }
        }
        val volumeUrl = "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/"
        return NovelChapterContent(
            siteId = SiteId.COPYNOVEL,
            novelId = pathWord,
            chapterId = target.chapterId,
            title = target.title,
            url = volumeUrl + target.chapterId,
            blocks = blocks,
            prevChapterUrl = previous?.let { volumeUrl + it },
            nextChapterUrl = next?.let { volumeUrl + it },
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
