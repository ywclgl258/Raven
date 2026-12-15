package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem

/** Work-level discussion. A chapter URL resolves to its parent work in the site plugin. */
fun interface WorkCommentSource {
    suspend fun loadComments(url: String, offset: Int): WorkCommentPage
}

data class WorkCommentPage(
    val comments: List<CommentItem>,
    val nextOffset: Int? = null,
)
