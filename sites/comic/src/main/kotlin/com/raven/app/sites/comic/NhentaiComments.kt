package com.raven.app.sites.comic

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.pageUriOrNull

internal class NhentaiDiscussion(val page: WorkCommentPage) : NhentaiResponse

internal fun NhentaiSitePlugin.galleryComments() = WorkCommentSource { url, offset ->
    val work = descriptor.pageUriOrNull(url)?.let { linkResolver.resolve(url) as? ResolvedLink.Gallery }
    val gallery = work?.id?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw SiteException.Unsupported("无法识别 nhentai 评论所属画廊", id)
    // The API owns the page size. Keep the cursor as a zero-based page index.
    require(offset in 0 until NhentaiSitePlugin.MAX_PAGE)
    fetchCommentPage(gallery, offset + 1).page
}

internal fun commentParser(gallery: Long, page: Int) = SitePageParser(394) {
    long(gallery)
    int(page)
}

internal fun NhentaiSitePlugin.decodeCommentPage(
    body: String, gallery: Long, page: Int, frame: ByteArray? = null,
): WorkCommentPage {
    val result = commentParser(gallery, page).decode(body, frame) {
        if (!hasRemaining()) return@decode ComicResponse.rejected(394)
        val next = int().takeIf { it > 0 }
        val total = int().takeIf { it >= 0 }
        val comments = buildList<CommentItem> {
            while (hasRemaining()) {
                val key = long().also { require(it > 0) }.toString()
                val name = text()
                val message = text()
                val date = long().takeIf { it in 1..253402300799L }?.let(::formatEpochSecondsDate).orEmpty()
                add(CommentItem(key, name, message, date))
            }
        }
        val targets = CommentTargets(gallery.toString(), comments.associate { it.id to 0 })
        ComicResponse(WorkCommentPage(comments, next, total, targets))
    }?.value
    if (result == null) throw SiteException.ParseError("nhentai 评论响应格式异常", id)
    return result
}
