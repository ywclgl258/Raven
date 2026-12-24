package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner

internal object CopynovelModels {

    private val ENTRY_SUFFIX_REGEX = Regex("""^(.+)-e(\d+)$""")
    private val LAST_SUFFIX_REGEX = Regex("""^(.+)-last$""")

    internal data class CopyContentEntry(
        val name: String,
        val contentType: Int,
        val content: String? = null,
        val startLines: Int = -1,
        val endLines: Int = -1,
    ) {
        val isText: Boolean get() = contentType == 1
        val isImage: Boolean get() = contentType == 2
    }

    internal data class CopyVolumeSummary(
        val id: String,
        val name: String,
        val prevId: String? = null,
        val nextId: String? = null,
        val contents: List<CopyContentEntry> = emptyList(),
    )

    internal data class CopyVolumeDetail(
        val bookPathWord: String,
        val bookName: String,
        val volume: CopyVolumeSummary,
        val txtAddr: String,
        val txtEncoding: String,
        val isLocked: Boolean,
        val isLoggedIn: Boolean,
        val isMobileBound: Boolean,
        val isVip: Boolean,
        /** Raw volume JSON (without `txt_addr`) for native grouping and chapter selection. */
        val volumeJson: String? = null,
    )

    internal data class GroupedEntry(
        val entryIndex: Int,
        val chapterId: String,
        val title: String,
        val isImageGroup: Boolean,
        val textEntry: CopyContentEntry? = null,
        val imageUrls: List<String> = emptyList(),
    )

    internal data class ParsedBookTarget(
        val pathWord: String,
        val volumeId: String? = null,
        val entryIndex: Int? = null,
        val openLast: Boolean = false,
    )

    fun buildVolumeChapters(
        pathWord: String,
        volume: CopyVolumeSummary,
        volumeJson: String? = null,
    ): List<NovelChapterRef> =
        groupVolumeEntries(volume, volumeJson).map { g ->
            NovelChapterRef(
                id = g.chapterId,
                title = g.title,
                url = "${CopynovelDescriptor.BASE_URL}/book/$pathWord/volume/${g.chapterId}",
                volumeTitle = volume.name,
            )
        }

    private fun RustParsers.Frame.readEntry(volume: CopyVolumeSummary): GroupedEntry {
        val index = int()
        val size = int()
        require(index in volume.contents.indices && size in 0..(volume.contents.size - index))
        val entry = volume.contents[index]
        require(if (size == 0) entry.isText else entry.isImage)
        return GroupedEntry(
            entryIndex = index,
            chapterId = "${volume.id}-e$index",
            title = text(),
            isImageGroup = size > 0,
            textEntry = entry.takeIf { it.isText },
            imageUrls = List(size) { text().also { require(it.startsWith("https://")) } },
        )
    }

    internal data class ChapterSelection(val entry: GroupedEntry, val previous: String?, val next: String?)

    fun selectChapter(
        volume: CopyVolumeSummary,
        target: Int?,
        openLast: Boolean,
        volumeJson: String? = null,
    ): ChapterSelection {
        fun emptyVolume(): Nothing =
            throw SiteException.ParseError("该卷暂无可阅读章节", siteId = SiteId.COPYNOVEL)

        if (volumeJson != null) {
            val selection = RustParsers.request(334, {
                int(target ?: 0)
                flag(openLast)
                text(volumeJson)
            }) {
                if (!flag()) emptyVolume()
                val previous = text().ifEmpty { null }
                val next = text().ifEmpty { null }
                ChapterSelection(readEntry(volume), previous, next)
            }
            // Op 322 accepts raw JSON. Op 334 also needs a target, a flag and a string length.
            if (selection != null) return selection
            if (volumeJson.encodeToByteArray().size <= (2 shl 20) - 3 * Int.SIZE_BYTES) {
                error("Rust op 334 unavailable")
            }
        }
        val entries = groupVolumeEntries(volume, volumeJson)
        if (entries.isEmpty()) emptyVolume()
        val index = when {
            openLast -> entries.lastIndex
            target != null -> findGroupIndex(entries, target)
            else -> 0
        }
        val previous = entries.getOrNull(index - 1)?.chapterId ?: volume.prevId?.let { "$it-last" }
        val next = entries.getOrNull(index + 1)?.chapterId ?: volume.nextId
        return ChapterSelection(entries[index], previous, next)
    }

    fun groupVolumeEntries(volume: CopyVolumeSummary, volumeJson: String? = null): List<GroupedEntry> {
        if (volumeJson == null) return kotlinGroups(volume)
        val entries = RustParsers.parseText(300, volumeJson) {
            buildList { while (hasRemaining()) add(readEntry(volume)) }
        }
        return checkNotNull(entries) { "Rust op 300 unavailable" }
    }

    private fun kotlinGroups(volume: CopyVolumeSummary): List<GroupedEntry> {
        val out = mutableListOf<GroupedEntry>()
        val entries = volume.contents
        var i = 0
        var textOrdinal = 0
        while (i < entries.size) {
            val entry = entries[i]
            if (entry.isText) {
                textOrdinal++
                val clean = CopynovelTextDecoder.stripVolumePrefix(entry.name, volume.name)
                    .ifBlank { "第${textOrdinal}章" }
                out += GroupedEntry(i, "${volume.id}-e$i", clean, isImageGroup = false, textEntry = entry)
                i++
            } else if (entry.isImage) {
                val startIdx = i
                val urls = mutableListOf<String>()
                while (i < entries.size && entries[i].isImage) {
                    val rawImg = entries[i].content?.trim().orEmpty()
                    val imgUrl = if (rawImg.startsWith("http://", ignoreCase = true)) {
                        "https://${rawImg.substring(7)}"
                    } else {
                        rawImg
                    }
                    if (imgUrl.startsWith("https://")) urls += imgUrl
                    i++
                }
                if (urls.isNotEmpty()) {
                    val title = if (urls.size == 1) {
                        CopynovelTextDecoder.stripVolumePrefix(entry.name, volume.name).ifBlank { "插图" }
                    } else {
                        "插图 (${urls.size}P)"
                    }
                    out += GroupedEntry(startIdx, "${volume.id}-e$startIdx", title, isImageGroup = true, imageUrls = urls)
                }
            } else {
                i++
            }
        }
        return out
    }

    fun findGroupIndex(grouped: List<GroupedEntry>, targetEntryIndex: Int): Int {
        val exact = grouped.indexOfFirst { it.entryIndex == targetEntryIndex }
        if (exact >= 0) return exact
        val enclosing = grouped.indexOfLast { it.entryIndex <= targetEntryIndex }
        return if (enclosing >= 0) enclosing else 0
    }

    fun parseBookPath(rawPath: String?): ParsedBookTarget? {
        val segments = rawPath?.trim('/')?.split('/')?.filter { it.isNotEmpty() }.orEmpty()
        if (segments.size < 2 || segments[0] != "book") return null
        val pathWord = HtmlUrlCleaner.decodePathSegment(segments[1]).takeIf { it.isNotBlank() } ?: return null
        if (segments.size == 2) return ParsedBookTarget(pathWord)
        if (segments.size >= 4 && segments[2] == "volume") {
            val seg = HtmlUrlCleaner.decodePathSegment(segments[3]).takeIf { it.isNotBlank() } ?: return null
            ENTRY_SUFFIX_REGEX.matchEntire(seg)?.let { m ->
                return ParsedBookTarget(pathWord, m.groupValues[1], m.groupValues[2].toIntOrNull(), openLast = false)
            }
            LAST_SUFFIX_REGEX.matchEntire(seg)?.let { m ->
                return ParsedBookTarget(pathWord, m.groupValues[1], entryIndex = null, openLast = true)
            }
            return ParsedBookTarget(pathWord, seg)
        }
        return null
    }
}
