package com.raven.app.sites.comic

internal data class ChapterEntry(val hid: String, val title: String)

internal data class ChapterData(
    val mangaTitle: String,
    val chapterTitle: String,
    val imageUrls: List<String>,
    val mangaId: String = "",
    val mangaSlug: String = "",
)
