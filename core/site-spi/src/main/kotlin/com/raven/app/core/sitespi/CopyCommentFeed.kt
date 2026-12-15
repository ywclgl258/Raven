package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonObject

/** Shared Copy-family read endpoints. Offsets count server records, including hidden or empty entries. */
enum class CopyCommentFeed(private val path: String, private val parameter: String) {
    COMIC("comments", "comic_id"),
    CHAPTER("roasts", "chapter_id"),
    BOOK("bookcomments", "book_id");

    companion object {
        val discussionLayout = DiscussionLayout(avatar = CommentAvatar.SMALL, dividers = false)
    }

    suspend fun load(
        siteId: SiteId,
        uuid: String,
        offset: Int,
        request: suspend (String, List<Pair<String, String>>) -> JsonObject,
    ): WorkCommentPage {
        if (uuid.isBlank()) throw SiteException.ParseError("未取得作品编号", siteId = siteId)
        val start = offset.coerceAtLeast(0)
        val result = request(
            path,
            listOf(parameter to uuid, "limit" to "20", "offset" to start.toString(), "platform" to "3"),
        )
        val records = result.safeArray("list")
            ?: throw SiteException.ParseError("评论列表格式异常", siteId = siteId)
        val comments = records.mapIndexedNotNull { index, row -> (row as? JsonObject)?.toComment(start + index) }
        val next = start + records.size
        val total = result.safeInt("total")?.takeIf { it >= next }
        val more = total?.let { next < it } ?: (records.size >= 20)
        return WorkCommentPage(comments, next.takeIf { records.isNotEmpty() && more }, total)
    }

    private fun JsonObject.toComment(position: Int): CommentItem? {
        val body = HtmlUrlCleaner.cleanText(safeString("comment").ifBlank { safeString("content") })
        if (body.isBlank()) return null
        val user = safeObject("user")
        val author = safeString("user_name").ifBlank { safeString("nickname") }
            .ifBlank { user?.safeString("nickname").orEmpty() }
        return CommentItem(
            id = safeString("id").ifBlank { safeString("uuid") }.ifBlank { "c-" + (position + 1) },
            author = HtmlUrlCleaner.cleanText(author).ifBlank { "匿名" },
            body = body,
            timestampLabel = safeString("create_at").ifBlank { safeString("datetime_created") },
            avatarUrl = safeString("user_avatar").ifBlank { user?.safeString("avatar").orEmpty() },
        )
    }
}
