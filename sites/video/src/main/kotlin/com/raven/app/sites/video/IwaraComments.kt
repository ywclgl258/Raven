package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.hasStableId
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
    val root = api.fetchObject(
        iwaraCommentUrl("$API_BASE/$target", offset / PAGE_SIZE), allowCache = false, authEpoch = epoch,
    )
    session.ensureEpoch(epoch)
    val rows = root.safeArray("results") ?: throw SiteException.ParseError("评论列表格式异常", SiteId.IWARA)
    val start = offset - offset % PAGE_SIZE
    val comments = IwaraPayloadParser.parseComments(rows, start, offset - start)
    val next = start + rows.size
    val total = root.safeInt("count")?.takeIf { it >= next }
    val more = rows.size == PAGE_SIZE && (total == null || next < total)
    val targets = comments.filter { it.hasStableId }.associate { it.id to 0 }
    WorkCommentPage(comments, next.takeIf { more && it > offset }, total, CommentTargets(target, targets))
}
