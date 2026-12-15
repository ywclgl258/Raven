package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem
import kotlinx.serialization.Serializable

/** The selected source determines the discussion scope, even when both use the same URL. */
fun interface WorkCommentSource {
    suspend fun loadComments(url: String, offset: Int): WorkCommentPage
}

@Serializable
data class WorkCommentRequest(
    val url: String,
    val offset: Int,
    val chapter: Boolean = false,
    val replyId: String? = null,
    val includeTargets: Boolean = false,
) {
    init {
        require(url.length in 1..8192 && offset >= 0)
        require(replyId == null || (!chapter && replyId.isNotBlank() && replyId.length <= 512))
    }
}

@Serializable
data class WorkCommentPage(
    val comments: List<CommentItem>,
    val nextOffset: Int? = null,
    val total: Int? = null,
    /** Only server-addressable rows appear here. Null preserves legacy action behaviour. */
    val targets: CommentTargets? = null,
) {
    @Deprecated("Binary compatibility with older site DEX", level = DeprecationLevel.HIDDEN)
    constructor(comments: List<CommentItem>, nextOffset: Int? = null, total: Int? = null) :
        this(comments, nextOffset, total, null)
}

@Serializable
data class CommentTargets(val subjectId: String, val replyCounts: Map<String, Int>) {
    init {
        require(subjectId.isNotBlank() && subjectId.length <= 512)
        require(replyCounts.all { (id, count) -> id.isNotBlank() && id.length <= 512 && count >= 0 })
    }
}

fun interface WorkReplySource {
    suspend fun loadReplies(url: String, parentId: String, offset: Int): WorkCommentPage
}

@Serializable
data class CommentOptions(
    val minLength: Int = 1,
    val maxLength: Int = CommentCommand.MAX_TEXT,
    val localLikes: Boolean = false,
) {
    init {
        require(minLength in 1..maxLength && maxLength <= CommentCommand.MAX_TEXT)
    }

    fun accepts(text: String): Boolean = text.trim().let {
        it.length <= CommentCommand.MAX_TEXT && it.codePointCount(0, it.length) in minLength..maxLength
    }
}

enum class CommentAction { POST, REPLY, LIKE }

@Serializable
data class CommentCommand(
    val url: String,
    val chapter: Boolean,
    val action: CommentAction,
    val commentId: String? = null,
    val text: String = "",
    val subjectId: String? = null,
) {
    init {
        require(subjectId == null || subjectId.isNotBlank() && subjectId.length <= 512)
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
    val options: CommentOptions = CommentOptions(),
    val replies: WorkReplySource? = null,
    private val send: suspend (CommentCommand) -> Unit,
) {
    @Deprecated("Binary compatibility with 1.1.10 site DEX", level = DeprecationLevel.HIDDEN)
    constructor(
        work: Set<CommentAction> = emptySet(),
        chapter: Set<CommentAction> = emptySet(),
        send: suspend (CommentCommand) -> Unit,
    ) : this(work, chapter, CommentOptions(), null, send)

    fun supported(forChapter: Boolean) = if (forChapter) chapter else work

    suspend fun submit(command: CommentCommand) {
        require(command.action in supported(command.chapter))
        require(command.action == CommentAction.LIKE || options.accepts(command.text))
        send(command)
    }
}
