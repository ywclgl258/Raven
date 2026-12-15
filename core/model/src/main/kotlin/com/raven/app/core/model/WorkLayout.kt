package com.raven.app.core.model

import kotlinx.serialization.Serializable

enum class WorkSection(val required: Boolean = false) {
    DESCRIPTION, TAGS, VIDEOS, CHAPTERS(true), PREVIEWS, TRACKS(true), COMMENTS, RELATED,
}

enum class ReaderSection {
    COMMENTS, SCOPE, LAYOUT, APPEARANCE, CONTROLS, FILTER, DISPLAY, AUTO_PAGE, EXPORT,
    TYPOGRAPHY, THEME, READING, TTS, THUMBNAILS, BOOKMARKS,
}

/** Order within each host pane. Missing lists preserve defaults, explicit lists select optional sections. */
@Serializable
data class WorkLayout(
    val detail: List<WorkSection>? = null,
    val reader: List<ReaderSection>? = null,
) {
    init {
        require(detail == null || detail.size == detail.distinct().size)
        require(reader == null || reader.size == reader.distinct().size)
    }

    fun sections(vararg available: WorkSection): List<WorkSection> {
        val order = detail ?: return available.toList()
        val missing = available.filter { it.required && it !in order }
        return missing + order.filter { it in available }
    }

    fun settings(available: List<ReaderSection>): List<ReaderSection> {
        val order = reader ?: return available
        val selected = order.filter { it in available }
        return selected.takeIf { list -> list.any { it != ReaderSection.COMMENTS } }
            ?: available.filterNot { it == ReaderSection.COMMENTS }
    }

    fun shows(section: WorkSection) = section.required || detail == null || section in detail

    companion object {
        val Default = WorkLayout()
    }
}
