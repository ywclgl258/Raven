package com.raven.app.core.sitespi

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
    val rows = distinctBy { it.id }
    val page = rows.drop(offset).take(100)
    val counts = page.filter { it.hasStableId }.map { it.id }.filter(stableId).associateWith { 0 }
    return WorkCommentPage(
        comments = page,
        nextOffset = (offset + page.size).takeIf { it < rows.size },
        total = rows.size,
        targets = CommentTargets(subjectId, counts),
    )
}
