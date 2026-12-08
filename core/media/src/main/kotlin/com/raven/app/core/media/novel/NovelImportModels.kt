package com.raven.app.core.media.novel

/** A chapter split out of an imported novel, with paragraph text only (images are dropped). */
data class NovelImportChapter(
    val id: String,
    val title: String,
    val paragraphs: List<String>,
)

data class NovelImportBook(
    val title: String,
    val author: String = "",
    val coverBytes: ByteArray? = null,
    val coverExtension: String = "",
    val chapters: List<NovelImportChapter>,
) {
    init {
        require(chapters.isNotEmpty()) { "没有解析到任何章节" }
    }
}

/** Hard limits shared by the EPUB/TXT parsers so a hostile file cannot exhaust memory. */
object NovelImportLimits {
    const val MAX_ENTRIES: Int = 10_000
    const val MAX_ENTRY_BYTES: Long = 20L * 1024L * 1024L
    const val MAX_TOTAL_BYTES: Long = 256L * 1024L * 1024L
    const val MAX_CHAPTERS: Int = 5_000
    const val MAX_PARAGRAPH_CHARS: Int = 20_000
    const val MAX_CHAPTER_CHARS: Int = 400_000
    const val TXT_FALLBACK_CHUNK_CHARS: Int = 8_000
    const val MAX_TITLE_LENGTH: Int = 160
}
