package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem
import kotlinx.serialization.Serializable

/** The selected source determines the discussion scope, even when both use the same URL. */
fun interface WorkCommentSource {
    suspend fun loadComments(url: String, offset: Int): WorkCommentPage
}

@Serializable
data class WorkCommentRequest(val url: String, val offset: Int, val chapter: Boolean = false) {
    init {
        require(url.length in 1..8192 && offset >= 0)
    }
}

@Serializable
data class WorkCommentPage(
    val comments: List<CommentItem>,
    val nextOffset: Int? = null,
    val total: Int? = null,
)
