package com.raven.app.core.model

import kotlinx.serialization.Serializable

enum class WorkSection(val required: Boolean = false) {
    DESCRIPTION, TAGS, VIDEOS, CHAPTERS(true), PREVIEWS, TRACKS(true), COMMENTS, RELATED,
}

enum class ReaderSection {
    COMMENTS, SCOPE, LAYOUT, APPEARANCE, CONTROLS, FILTER, DISPLAY, AUTO_PAGE, EXPORT,
    TYPOGRAPHY, THEME, READING, TTS, THUMBNAILS, BOOKMARKS,
    CATALOG, MODE, SPREAD, SETTINGS, PREVIOUS, NEXT,
}

/** Order within each host pane. Missing lists preserve defaults, explicit lists select optional sections. */
@Serializable
data class WorkLayout(
    val detail: List<WorkSection>? = null,
    val reader: List<ReaderSection>? = null,
    val menu: ReaderMenuLayout = ReaderMenuLayout(),
    val discussion: DiscussionLayout = DiscussionLayout(),
) {
    // Old site DEX files call both the full and the default-argument constructor.
    @Deprecated("Binary compatibility with work-v1", level = DeprecationLevel.HIDDEN)
    constructor(detail: List<WorkSection>? = null, reader: List<ReaderSection>? = null) :
        this(detail, reader, ReaderMenuLayout(), DiscussionLayout())

    init {
        require(detail == null || detail.size == detail.distinct().size)
        require(reader == null || reader.size == reader.distinct().size)
        require(reader.orEmpty().none { it in toolbarOnly })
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
        private val toolbarOnly = setOf(
            ReaderSection.CATALOG, ReaderSection.MODE, ReaderSection.SPREAD,
            ReaderSection.SETTINGS, ReaderSection.PREVIOUS, ReaderSection.NEXT,
        )
        val Default = WorkLayout()
    }
}
