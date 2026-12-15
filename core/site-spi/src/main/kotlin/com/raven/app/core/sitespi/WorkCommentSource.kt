package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem
import kotlinx.serialization.Serializable

/** Work-level discussion. A chapter URL resolves to its parent work in the site plugin. */
fun interface WorkCommentSource {
    suspend fun loadComments(url: String, offset: Int): WorkCommentPage
}

@Serializable
data class WorkCommentRequest(val url: String, val offset: Int) {
    init {
        require(url.length in 1..8192 && offset >= 0)
    }
}

@Serializable
data class WorkCommentPage(
    val comments: List<CommentItem>,
    val nextOffset: Int? = null,
)
