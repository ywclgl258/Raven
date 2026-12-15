package com.raven.app.core.model

import kotlinx.serialization.Serializable

enum class ReaderTopAction { DETAIL, BOOKMARK, FAVORITE, SEARCH, AUTO_SCROLL, LISTEN }
enum class ReaderSideRow { DEFAULT, PROGRESS, TOOLBAR }

@Serializable
data class ReaderMenuLayout(
    val top: List<ReaderTopAction>? = null,
    val toolbar: List<ReaderSection>? = null,
    val more: List<ReaderSection>? = null,
    val left: ReaderSection? = ReaderSection.PREVIOUS,
    val right: ReaderSection? = ReaderSection.NEXT,
    val sideRow: ReaderSideRow = ReaderSideRow.DEFAULT,
    val progressBelow: Boolean = false,
) {
    init {
        require(top == null || top.size == top.distinct().size)
        listOfNotNull(toolbar, more).forEach { require(it.size == it.distinct().size) }
        require(left == null || left != right)
    }
}

enum class CommentAvatar { HIDDEN, SMALL, MEDIUM, LARGE }
enum class CommentStyle { COMPACT, STANDARD, RELAXED }

@Serializable
data class DiscussionLayout(
    val previewCount: Int = 6,
    val previewLines: Int = 3,
    val collapsed: Boolean = false,
    val avatar: CommentAvatar = CommentAvatar.MEDIUM,
    val style: CommentStyle = CommentStyle.STANDARD,
    val showTime: Boolean = true,
    val showLikes: Boolean = true,
    val dividers: Boolean = true,
    val detailCount: Int = 15,
) {
    init {
        require(previewCount in 0..20 && previewLines in 1..10 && detailCount in 1..50)
    }
}
