package com.raven.app.sites.gallery

import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.discussionPage
import com.raven.app.core.sitespi.readOnlyDiscussion

/**
 * 4KUp (`https://4kup.net`) photo-set archive plugin built declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - GeneratePress single-page WordPress posts (`/<slug>/`) with images hosted on Blogger / Google
 *   CDNs (`blogger.googleusercontent.com`, `googleusercontent.com`, `lh*.ggpht.com`).
 * - Article `img[src]` uses `data:image/gif` placeholders while full-size images live on
 *   `a.thumb-photo[href]` (with thumbnails on `img[data-src]`), so anchor high-res fallback wins
 *   and gallery cover derives from the first extracted full-size image.
 * - Detail pages include related galleries under `.related-articles .related-article` ("YOU MAY LIKE")
 *   and standard WordPress `#comments` comment lists.
 */
class FourKupSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = buildFourKupConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val directorySource: DirectorySource = PhotoArchiveDirectory(httpClient, descriptor)
    override val feedSource: FeedSource = engine
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val linkResolver: LinkResolver = engine
    override val commentSource = WorkCommentSource { url, offset ->
        val canonical = engine.canonicalizePostUrl(url)
            ?: throw SiteException.ParseError("无法识别图集地址", id)
        val post = engine.routes.extractPostId(canonical)
            ?: throw SiteException.ParseError("未取得图集编号", id)
        val page = engine.fetchPostPage(canonical, contentPage = 1)
        val comments = page.rustComments() ?: throw SiteException.ParseError("无法解析图集评论", id)
        comments.discussionPage(post, offset) { key -> key.all(Char::isDigit) }
    }

    override suspend fun workFeatures() = readOnlyDiscussion(
        commentSource,
        photoLayout(ReaderSection.COMMENTS, ReaderSection.AUTO_PAGE).copy(
            discussion = DiscussionLayout(avatar = CommentAvatar.SMALL, dividers = false),
        ),
    )
}
