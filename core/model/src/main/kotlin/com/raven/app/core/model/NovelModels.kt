package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class NovelChapterRef(
    val id: String,
    val title: String,
    val url: String,
    val volumeTitle: String = "",
)

@Serializable
data class NovelVolume(
    val title: String,
    val coverUrl: String = "",
    val chapters: List<NovelChapterRef> = emptyList(),
    val id: String = "",
    val detailUrl: String = "",
    val lazyChapters: Boolean = false,
)

@Serializable
data class NovelDetail(
    val item: MediaItem,
    val description: String = "",
    val statusLabel: String = "",
    val imprint: String = "",
    val authors: List<AuthorRef> = emptyList(),
    val tags: List<TagRef> = emptyList(),
    val volumes: List<NovelVolume> = emptyList(),
    val related: List<MediaItem> = emptyList(),
) {
    val allChapters: List<NovelChapterRef> get() = volumes.flatMap { it.chapters }
}

@Serializable
sealed interface NovelContentBlock {
    @Serializable
    data class Paragraph(val text: String) : NovelContentBlock

    @Serializable
    data class Image(val url: String, val referer: String = "") : NovelContentBlock
}

@Serializable
data class NovelChapterContent(
    val siteId: SiteId,
    val novelId: String,
    val chapterId: String,
    val title: String,
    val url: String,
    val blocks: List<NovelContentBlock>,
    val prevChapterUrl: String? = null,
    val nextChapterUrl: String? = null,
)
