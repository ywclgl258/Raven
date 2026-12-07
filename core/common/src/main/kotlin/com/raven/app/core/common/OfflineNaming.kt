package com.raven.app.core.common

/**
 * Stable filesystem token shared by download writers and readers so an offline novel chapter
 * written by the download engine is found by the reader cache without duplicated naming rules.
 */
object OfflineNaming {
    private val unsafe = Regex("[^A-Za-z0-9._-]")

    fun token(raw: String): String = raw.trim().replace(unsafe, "_").ifEmpty { "default" }

    fun chapterFileName(chapterId: String): String = "ch_${token(chapterId)}.json"
}
