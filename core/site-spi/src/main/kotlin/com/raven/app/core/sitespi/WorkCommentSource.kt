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

enum class CommentAction { POST, REPLY, LIKE }

@Serializable
data class CommentCommand(
    val url: String,
    val chapter: Boolean,
    val action: CommentAction,
    val commentId: String? = null,
    val text: String = "",
) {
    init {
        require(url.isNotBlank() && url.length <= 8192)
        require((action == CommentAction.POST) == (commentId == null))
        require(commentId == null || (commentId.isNotBlank() && commentId.length <= 512))
        require(if (action == CommentAction.LIKE) text.isEmpty() else text.isNotBlank() && text.length <= MAX_TEXT)
    }

    companion object {
        const val MAX_TEXT = 1000
    }
}

/** Return normally only after the server has confirmed the mutation. Never retry automatically. */
class CommentInteractions(
    val work: Set<CommentAction> = emptySet(),
    val chapter: Set<CommentAction> = emptySet(),
    private val send: suspend (CommentCommand) -> Unit,
) {
    fun supported(forChapter: Boolean) = if (forChapter) chapter else work

    suspend fun submit(command: CommentCommand) {
        require(command.action in supported(command.chapter))
        send(command)
    }
}
