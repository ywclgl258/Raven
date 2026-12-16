package com.raven.app.sites.comic

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.pageUriOrNull
import kotlinx.serialization.json.JsonObject

internal fun NhentaiSitePlugin.galleryComments() = WorkCommentSource { url, offset ->
    val work = descriptor.pageUriOrNull(url)?.let { linkResolver.resolve(url) as? ResolvedLink.Gallery }
    val gallery = work?.id?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw SiteException.Unsupported("无法识别 nhentai 评论所属画廊", id)
    // The API owns the page size. Keep the cursor as a zero-based page index.
    require(offset in 0 until NhentaiSitePlugin.MAX_PAGE)
    val page = offset + 1
    val root = fetchJson("${descriptor.baseUrl}/api/v2/galleries/$gallery/comments?page=$page", forceRefresh = true)
        .asObjectOrThrow("nhentai 评论响应格式异常")
    val rows = root["result"]?.asArrayOrNull() ?: throw SiteException.ParseError("nhentai 未返回评论列表", id)
    val pages = root.intOrZero("num_pages")
    val total = root.longOrNull("total")?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    if (rows.size > 100 || (rows.isNotEmpty() && pages < page)) {
        throw SiteException.ParseError("nhentai 评论分页信息异常", id)
    }
    val comments = rows.mapNotNull { it.asObjectOrNull()?.let { row -> parseComment(row, gallery) } }
        .distinctBy(CommentItem::id)
    if (comments.isEmpty() && (rows.isNotEmpty() || (page == 1 && (total ?: 0) > 0))) {
        throw SiteException.ParseError("nhentai 未返回可识别的评论", id)
    }
    WorkCommentPage(
        comments, page.takeIf { it < pages && rows.isNotEmpty() }, total,
        CommentTargets(gallery.toString(), comments.associate { it.id to 0 }),
    )
}

private fun NhentaiSitePlugin.parseComment(row: JsonObject, gallery: Long): CommentItem? {
    if (row.longOrNull("gallery_id") != gallery) return null
    val key = row.longOrNull("id")?.takeIf { it > 0 } ?: return null
    val text = HtmlUrlCleaner.cleanText(row.stringOrEmpty("body")).ifBlank { return null }
    val name = row["poster"]?.asObjectOrNull()?.stringOrEmpty("username").orEmpty()
    return CommentItem(
        id = key.toString(),
        author = HtmlUrlCleaner.cleanText(name).ifBlank { "匿名" },
        body = text,
        timestampLabel = row.longOrNull("post_date")?.takeIf { it in 1..253402300799L }
            ?.let(::formatEpochSecondsDate).orEmpty(),
    )
}
