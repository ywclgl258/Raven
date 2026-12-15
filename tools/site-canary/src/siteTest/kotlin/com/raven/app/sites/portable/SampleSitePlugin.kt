package com.raven.app.sites.portable

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkFeatures
import kotlinx.serialization.json.Json

/** Instrumentation fixture compiled only on the publisher side. */
class SampleSitePlugin(private val http: HttpClientAdapter) : SitePlugin, FeedSource, SearchSource, VideoSource {
    override val descriptor = SiteDescriptor(
        id = SiteId("samplefeed"),
        displayName = "Sample Feed",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "sample.example",
        capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.COMMENTS),
    )
    override val feedSource: FeedSource get() = this
    override val searchSource: SearchSource get() = this
    override val videoSource: VideoSource get() = this

    override suspend fun workFeatures() = WorkFeatures(
        layout = WorkLayout(
            detail = listOf(WorkSection.TAGS, WorkSection.DESCRIPTION, WorkSection.COMMENTS),
            reader = listOf(ReaderSection.THEME, ReaderSection.COMMENTS, ReaderSection.TYPOGRAPHY),
        ),
        comments = WorkCommentSource { url, offset -> read<WorkCommentPage>("$url/comments?offset=$offset") },
    )

    override suspend fun loadHome(language: ComicLanguage) =
        HomeFeed(id, primaryFeedPage = loadFeed(FeedRequest(id, language = language)))

    override suspend fun loadFeed(request: FeedRequest): FeedPage =
        read("${descriptor.baseUrl}/feed?page=${request.page}")

    override suspend fun search(request: FeedRequest): FeedPage =
        read("${descriptor.baseUrl}/search?q=${HtmlUrlCleaner.encodeQueryParam(request.query.orEmpty())}")

    override suspend fun loadVideoDetail(url: String): VideoDetail = read(url)

    private suspend inline fun <reified T> read(url: String) =
        Json.decodeFromString<T>(http.getText(url, siteId = id).bodyText())
}
