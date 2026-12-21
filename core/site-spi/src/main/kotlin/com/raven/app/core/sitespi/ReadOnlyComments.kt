package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.WorkLayout

/** Enable device marks without advertising any remote mutations. */
fun readOnlyDiscussion(
    comments: WorkCommentSource? = null,
    layout: WorkLayout = WorkLayout.Default,
): WorkFeatures = WorkFeatures(
    layout = layout,
    comments = comments,
    interactions = CommentInteractions(options = CommentOptions(localLikes = true)) {
        throw SiteException.Unsupported("此评论区仅支持浏览")
    },
)

/** Positions change on refresh and must never become keys for saved likes. */
fun positionalCommentId(index: Int): String = "row:$index"

val CommentItem.hasStableId: Boolean
    get() = id.isNotBlank() && id.length <= 512 && !id.startsWith("row:")

/** The surrounding HTML contains the whole discussion. Do not request any gallery image pages. */
fun List<CommentItem>.discussionPage(
    subjectId: String,
    offset: Int,
    stableId: (String) -> Boolean,
): WorkCommentPage {
    require(offset >= 0)
    val result = nativeDiscussionPage(offset) ?: run {
        val rows = distinctBy { it.id }
        val page = rows.drop(offset).take(DISCUSSION_PAGE_SIZE)
        WorkCommentPage(page, (offset + page.size).takeIf { it < rows.size }, rows.size)
    }
    val counts = result.comments.filter { it.hasStableId }.map { it.id }.filter(stableId).associateWith { 0 }
    return result.copy(targets = CommentTargets(subjectId, counts))
}

private const val DISCUSSION_PAGE_SIZE = 100

internal fun List<CommentItem>.nativeDiscussionPage(offset: Int): WorkCommentPage? {
    val rows = this
    return RustParsers.request(48, {
        int(offset)
        int(DISCUSSION_PAGE_SIZE)
        int(rows.size)
        rows.forEach { text(it.id) }
    }) {
        val total = int().also { require(it in 0..rows.size) }
        val next = int().takeIf { it >= 0 }
        val page = indices(rows.size)
        require(page.size == (total - offset).coerceIn(0, DISCUSSION_PAGE_SIZE))
        require(next == (offset + page.size).takeIf { it < total })
        WorkCommentPage(page.map(rows::get), next, total)
    }
}
