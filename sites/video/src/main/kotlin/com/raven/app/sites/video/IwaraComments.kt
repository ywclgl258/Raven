package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.hasStableId
import com.raven.app.core.sitespi.positionalCommentId
import com.raven.app.sites.video.IwaraPayloadParser.buildImageUrl
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE

private const val PAGE_SIZE = 12

internal fun iwaraCommentUrl(endpoint: String, page: Int = 0) =
    "$endpoint/comments?limit=$PAGE_SIZE&page=$page"

internal fun iwaraComments(api: IwaraApi, session: IwaraSession) = WorkCommentSource { url, offset ->
    require(offset in 0..(Int.MAX_VALUE - PAGE_SIZE))
    val target = listOf("video", "image").firstNotNullOfOrNull { type ->
        IwaraLinkResolver.extractMediaId(url, type)?.takeIf { it.length <= 506 }?.let { "$type/$it" }
    } ?: throw SiteException.ParseError("无法识别 Iwara 讨论地址", SiteId.IWARA)
    val epoch = session.epoch()
    val anonymous = !session.hasToken()
    val body = api.fetchCommentBody(iwaraCommentUrl("$API_BASE/$target", offset / PAGE_SIZE), epoch)
    session.ensureEpoch(epoch)
    val native = if (anonymous && !session.hasToken()) nativeIwaraDiscussion(body, target, offset) else null
    val page = native ?: iwaraDiscussion(api.decodeObject(body), target, offset)
    session.ensureEpoch(epoch)
    page
}

internal fun RustParsers.Frame.readIwaraComments(): List<CommentItem> =
    List(count(28)) {
        val index = int()
        val id = text().ifBlank { positionalCommentId(index) }
        val author = text()
        val body = text()
        val date = text()
        val avatar = text()
        val name = text()
        CommentItem(
            id = id, author = author, body = body, timestampLabel = date,
            avatarUrl = if (avatar.isBlank() || name.isBlank()) "" else buildImageUrl("avatar", avatar, name),
        )
    }

internal fun nativeIwaraDiscussion(body: String, target: String, offset: Int): WorkCommentPage? =
    RustParsers.request(148, {
        int(offset)
        int(PAGE_SIZE)
        text(body)
    }) {
        if (!hasRemaining()) return@request NativeVideoResult.invalid(148)
        val next = int().takeIf { it >= 0 }
        val total = int().takeIf { it >= 0 }
        require(next == null || next > offset && (total == null || next < total))
        NativeVideoResult(discussionPage(target, readIwaraComments(), next, total))
    }?.value

internal fun iwaraDiscussion(root: JsonObject, target: String, offset: Int): WorkCommentPage {
    val rows = root.safeArray("results") ?: throw SiteException.ParseError("评论列表格式异常", SiteId.IWARA)
    val start = offset - offset % PAGE_SIZE
    val comments = IwaraPayloadParser.parseComments(rows, start, offset - start)
    val next = start + rows.size
    val total = root.safeInt("count")?.takeIf { it >= next }
    val more = rows.size == PAGE_SIZE && (total == null || next < total)
    return discussionPage(target, comments, next.takeIf { more && it > offset }, total)
}

private fun discussionPage(target: String, comments: List<CommentItem>, next: Int?, total: Int?): WorkCommentPage {
    val targets = comments.filter { it.hasStableId }.associate { it.id to 0 }
    return WorkCommentPage(comments, next, total, CommentTargets(target, targets))
}
