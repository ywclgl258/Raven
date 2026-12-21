package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind

private val labels = mapOf("category" to "分类", "accessLabel" to "阅读权限", "status" to "状态")
private val videoLengths = listOf(300 to "不足 5 分钟", 1200 to "5–19 分钟", 3600 to "20–59 分钟")
private val audioLengths = listOf(1800 to "不足 30 分钟", 3600 to "30–59 分钟", 7200 to "1 小时至不足 2 小时")
private val pageRanges = listOf(20 to "不足 20 页", 50 to "20 至 49 页", 100 to "50 至 99 页")
private val timeBands = mapOf(MediaKind.VIDEO to videoLengths, MediaKind.AUDIO to audioLengths)

private fun MediaItem.facets(): Map<String, String> = buildMap {
    val bands = timeBands[kind]
    val seconds = durationSeconds
    if (bands != null && seconds != null && seconds > 0) {
        val last = if (kind.isAudio) "2 小时及以上" else "1 小时及以上"
        put("时长", bands.firstOrNull { seconds < it.first }?.second ?: last)
    }
    val pages = pageCount
    if (kind.isGallery && !kind.isSerialComic && pages != null && pages > 0) {
        put("页数", pageRanges.firstOrNull { pages < it.first }?.second ?: "100 页及以上")
    }
    if (kind.isVideo) {
        rating?.takeIf { it > 0 && it <= 5 }?.let {
            put("评分", if (it >= 4.5f) "4.5 分及以上" else "低于 4.5 分")
        }
        if (!previewUrl.isNullOrBlank()) put("预览", "含预览")
    }
    language?.takeIf { it.isNotBlank() }?.let { put("语言", it) }
    labels.forEach { (key, name) -> extra[key]?.takeIf(String::isNotBlank)?.let { put(name, it) } }
    extra.entries.asSequence().filter { it.key.startsWith("filter.") }.take(6).forEach { (key, value) ->
        val name = key.removePrefix("filter.").trim()
        if (name.length in 1..12 && value.isNotBlank() && value.length <= 32) put(name, value.trim())
    }
}

internal data class LoadedSelection(
    val query: String = "",
    val fields: Map<String, String> = emptyMap(),
) {
    val active get() = query.isNotBlank() || fields.isNotEmpty()
    fun pick(name: String, value: String) = copy(
        fields = if (fields[name] == value) fields - name else fields + (name to value),
    )
}

internal class LoadedFeedIndex(private val items: List<MediaItem>) {
    private val rows = items.map { it.facets() }
    val choices: Map<String, List<String>> = nativeChoices() ?: fallbackChoices()

    private fun RustParsers.Packet.writeFields(fields: Map<String, String>) {
        int(fields.size)
        fields.forEach { (name, value) ->
            text(name)
            text(value)
        }
    }

    private fun RustParsers.Packet.writeItem(index: Int, item: MediaItem) {
        writeFields(rows[index])
        text(item.author?.name.orEmpty())
        int(item.tags.size)
        item.tags.forEach { text(it.label) }
    }

    internal fun nativeChoices(): Map<String, List<String>>? = RustParsers.request(91, {
        int(items.size)
        items.forEachIndexed { index, item -> writeItem(index, item) }
    }) {
        buildMap {
            repeat(count(2 * Int.SIZE_BYTES)) {
                val name = text()
                val values = List(count(Int.SIZE_BYTES)) { text() }
                put(name, values)
            }
        }
    }

    private fun fallbackChoices() = rows.asSequence().flatMap { it.entries }
        .groupBy({ it.key }, { it.value })
        .filterValues { it.size < items.size || it.distinct().size > 1 }
        .entries.take(10).associate { it.key to it.value.distinct().take(24) } + frequentChoices()

    private fun frequentChoices(): Map<String, List<String>> {
        fun repeated(values: Sequence<String>) = values.filter { it.isNotBlank() && it.length <= 32 }
            .groupingBy { it }.eachCount().entries.filter { it.value in 2 until items.size }
            .sortedByDescending { it.value }.take(12).map { it.key }
        return mapOf(
            "常见标签" to repeated(items.asSequence().flatMap { item -> item.tags.map { it.label }.distinct() }),
            "创作者" to repeated(items.asSequence().mapNotNull { it.author?.name }),
        ).filterValues { it.isNotEmpty() }
    }

    fun filter(selection: LoadedSelection): List<MediaItem> {
        if (!selection.active) return items
        val words = selection.query.trim().split(WHITESPACE).filter(String::isNotBlank)
        nativeFilter(selection.fields, words)?.let { return it }
        return items.filterIndexed { index, item ->
            val fields = rows[index]
            selection.fields.all { (name, value) ->
                when (name) {
                    "创作者" -> item.author?.name == value
                    "常见标签" -> item.tags.any { it.label == value }
                    else -> fields[name] == value
                }
            } &&
                words.all { word -> item.matchesWord(word) || fields.values.any { it.contains(word, true) } }
        }
    }

    internal fun nativeFilter(fields: Map<String, String>, words: List<String>): List<MediaItem>? {
        // A null author and an empty author string are distinct under exact field matching.
        if (fields["创作者"] == "") return null
        return RustParsers.request(92, {
            writeFields(fields)
            strings(words)
            int(items.size)
            items.forEachIndexed { index, item ->
                writeItem(index, item)
                if (words.isNotEmpty()) {
                    text(item.id)
                    int(1 + item.tags.size + SEARCH_KEYS.size)
                    text(item.title)
                    item.tags.forEach { text(it.slug) }
                    SEARCH_KEYS.forEach { text(item.extra[it].orEmpty()) }
                }
            }
        }) {
            indices(items.size).map(items::get)
        }
    }

    private fun MediaItem.matchesWord(word: String): Boolean =
        title.contains(word, true) || id.equals(word, true) || author?.name?.contains(word, true) == true ||
            tags.any { it.label.contains(word, true) || it.slug.contains(word, true) } ||
            SEARCH_KEYS.any { extra[it]?.contains(word, true) == true }

    private companion object {
        val WHITESPACE = Regex("""\s+""")
        val SEARCH_KEYS = listOf("vas", "japaneseTitle", "summary", "lastChapter", "badge")
    }
}
