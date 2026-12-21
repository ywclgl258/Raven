package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Work and chapter endpoints share the same identifiers for reading and posting. */
enum class CopyCommentFeed(val owner: SiteId, private val resource: String, private val parameter: String) {
    COMIC(SiteId.MANGACOPY, "comment", "comic_id"),
    CHAPTER(SiteId.MANGACOPY, "roast", "chapter_id"),
    BOOK(SiteId.COPYNOVEL, "bookcomment", "book_id");

    companion object {
        val discussionLayout = DiscussionLayout(avatar = CommentAvatar.SMALL, dividers = false)
        private val identifier = Regex("[a-zA-Z0-9_-]{1,128}")
        fun forCommand(site: SiteId, command: CommentCommand): CopyCommentFeed? =
            entries.singleOrNull { it.owner == site && (it == CHAPTER) == command.chapter }
    }

    fun postUrl(host: String): String {
        require(CopyAppProtocol.isPinnedApiHost(host))
        val suffix = if (this == CHAPTER) "" else "?platform=3"
        return "https://$host/api/v3/member/$resource$suffix"
    }

    fun postBody(command: CommentCommand): String {
        val subject = requireNotNull(command.subjectId)
        require(identifier.matches(subject) && command.chapter == (this == CHAPTER))
        require(command.action != CommentAction.LIKE)
        val fields = linkedMapOf(parameter to subject)
        if (this == CHAPTER) {
            require(command.action == CommentAction.POST)
            require(java.net.URI(command.url).path.trimEnd('/').endsWith("/chapter/$subject"))
            fields["roast"] = command.text.trim()
            fields["_update"] = "true"
        } else {
            fields["comment"] = command.text.trim()
            val parent = command.commentId
            require(parent == null || identifier.matches(parent))
            if (parent != null || this == BOOK) fields["reply_id"] = parent.orEmpty()
        }
        return encodeForm(fields)
    }

    suspend fun load(
        siteId: SiteId,
        uuid: String,
        offset: Int,
        request: suspend (String, List<Pair<String, String>>) -> JsonObject,
    ): WorkCommentPage = load(siteId, uuid, offset, null, request)

    suspend fun load(
        siteId: SiteId,
        uuid: String,
        offset: Int,
        parentId: String?,
        request: suspend (String, List<Pair<String, String>>) -> JsonObject,
    ): WorkCommentPage {
        require(parentId == null || this != CHAPTER && identifier.matches(parentId))
        if (uuid.isBlank()) throw SiteException.ParseError("未取得作品编号", siteId = siteId)
        val start = offset.coerceAtLeast(0)
        val result = request(
            "${resource}s",
            buildList {
                add(parameter to uuid)
                if (parentId != null) add("reply_id" to parentId)
                add("limit" to "20")
                add("offset" to start.toString())
                add("platform" to "3")
            },
        )
        val records = result.safeArray("list")
            ?: throw SiteException.ParseError("评论列表格式异常", siteId = siteId)
        val subject = uuid.takeIf { siteId == owner }
        nativeDiscussion(records, start, result.safeInt("total"), subject)?.let { return it }
        return kotlinDiscussion(records, start, result.safeInt("total"), subject)
    }

    internal fun nativeDiscussion(records: JsonArray, start: Int, reportedTotal: Int?, subject: String?): WorkCommentPage? =
        RustParsers.request(49, {
            int(start)
            int(reportedTotal ?: -1)
            int(records.size)
            for (record in records) {
                val row = record as? JsonObject
                flag(row != null)
                if (row == null) continue
                // Project only public display fields. Keep user objects, URLs and session metadata local.
                text(row.safeString("comment"))
                text(row.safeString("content"))
                text(row.safeString("parent_user_name"))
                text(row.safeString("user_name"))
                text(row.safeString("nickname"))
                text(row.safeObject("user")?.safeString("nickname").orEmpty())
                text(row.safeString("id"))
                text(row.safeString("uuid"))
                int(row.safeInt("count") ?: 0)
            }
        }) {
            val next = int().takeIf { it >= 0 }
            val total = int().takeIf { it >= 0 }
            require(next == null || next > start && (total == null || next < total))
            val targets = mutableMapOf<String, Int>()
            val comments = buildList {
                while (hasRemaining()) {
                    val index = int().also { require(it in records.indices) }
                    val source = requireNotNull(records[index] as? JsonObject)
                    val id = text()
                    val author = text()
                    val body = text()
                    val replies = int().also { require(it >= 0) }
                    if (id != "0" && identifier.matches(id)) targets[id] = replies
                    add(source.commentItem(id, author, body))
                }
            }
            WorkCommentPage(comments, next, total, subject?.let { CommentTargets(it, targets) })
        }

    internal fun kotlinDiscussion(records: JsonArray, start: Int, reportedTotal: Int?, subject: String?): WorkCommentPage {
        val rows = records.mapIndexedNotNull { index, row ->
            val data = row as? JsonObject ?: return@mapIndexedNotNull null
            data.toComment(start + index)?.let { it to data }
        }
        val targets = rows.mapNotNull { (comment, row) ->
            comment.id.takeIf { it != "0" && identifier.matches(it) }
                ?.let { it to (row.safeInt("count") ?: 0).coerceAtLeast(0) }
        }.toMap()
        val next = start + records.size
        val total = reportedTotal?.takeIf { it >= next }
        val more = total?.let { next < it } ?: (records.size >= 20)
        return WorkCommentPage(
            rows.map { it.first }, next.takeIf { records.isNotEmpty() && more }, total,
            subject?.let { CommentTargets(it, targets) },
        )
    }

    private fun JsonObject.toComment(position: Int): CommentItem? {
        val body = HtmlUrlCleaner.cleanText(safeString("comment").ifBlank { safeString("content") })
        if (body.isBlank()) return null
        val parent = HtmlUrlCleaner.cleanText(safeString("parent_user_name"))
        val user = safeObject("user")
        val author = safeString("user_name").ifBlank { safeString("nickname") }
            .ifBlank { user?.safeString("nickname").orEmpty() }
        return commentItem(
            id = safeString("id").ifBlank { safeString("uuid") }.ifBlank { "row:${position + 1}" },
            author = HtmlUrlCleaner.cleanText(author).ifBlank { "匿名" },
            body = if (parent.isBlank()) body else "回复 @$parent　$body",
        )
    }

    private fun JsonObject.commentItem(id: String, author: String, body: String) = CommentItem(
        id = id,
        author = author,
        body = body,
        timestampLabel = safeString("create_at").ifBlank { safeString("datetime_created") },
        avatarUrl = safeString("user_avatar").ifBlank { safeObject("user")?.safeString("avatar").orEmpty() },
    )
}
