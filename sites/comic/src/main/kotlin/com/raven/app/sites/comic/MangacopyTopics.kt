package com.raven.app.sites.comic

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.htmlPageRequest
import com.raven.app.core.sitespi.pageOffset
import java.io.IOException

private const val TOPICS_PER_PAGE = 6
private val topicSlugPattern = Regex("^[a-zA-Z0-9_-]+$")

internal fun ComicUrl.topicSlug(): String? = pathSegments
    .takeIf { isDefaultHttpsPort && it.size == 2 && it.first() == "topic" }
    ?.last()?.takeIf(topicSlugPattern::matches)

internal class MangacopyTopics(
    private val descriptor: SiteDescriptor,
    private val http: HttpClientAdapter,
) : DirectorySource {
    override fun filterLoadedPages(section: String) = section == "topics"

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (section != "topics" || page < 1) return emptyList()
        val url = "${descriptor.baseUrl}/topic?offset=${pageOffset(page, TOPICS_PER_PAGE)}&limit=$TOPICS_PER_PAGE"
        val entries = fetch(url, directory = true).second.map { row ->
            DirectoryEntry(descriptor.id, row.slug, row.title, "${descriptor.baseUrl}/topic/${row.slug}", coverUrl = row.cover)
        }
        if (page == 1 && entries.isEmpty()) throw SiteException.ParseError("拷贝漫画专题目录为空", descriptor.id)
        return entries.filterDirectory(query)
    }

    suspend fun loadFeed(request: FeedRequest): FeedPage {
        val slug = request.category?.takeIf(topicSlugPattern::matches)
            ?: throw SiteException.ParseError("拷贝漫画专题地址无效", descriptor.id)
        val (title, entries) = fetch("${descriptor.baseUrl}/topic/$slug", directory = false)
        if (entries.isEmpty()) throw SiteException.ParseError("拷贝漫画专题未返回作品", descriptor.id)
        return FeedPage(
            items = entries.map { row ->
                MediaItem(
                    siteId = descriptor.id, id = row.slug, kind = MediaKind.SERIAL_COMIC,
                    url = "${descriptor.baseUrl}/comic/${row.slug}", title = row.title, coverUrl = row.cover,
                )
            },
            title = title.ifBlank { "漫画专题" },
        )
    }

    private data class Card(val slug: String, val title: String, val cover: String)

    private suspend fun fetch(url: String, directory: Boolean): Pair<String, List<Card>> {
        val parser = SitePageParser(if (directory) 339 else 337)
        val result = try {
            parser.fetch(http, htmlPageRequest(url, descriptor, userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA))
        } catch (error: IOException) {
            throw SiteException.Network("拷贝漫画专题请求失败", siteId = descriptor.id, cause = error)
        }
        val response = result.response
        response.throwIfNotSuccessful(descriptor.id, descriptor.displayName)
        val target = ComicUrl.parseStrictHttps(response.finalUrl)
        if (target == null || !descriptor.matchesHost(target.host) ||
            target.encodedPath != ComicUrl.requireParse(url, descriptor.id).encodedPath
        ) throw SiteException.ParseError("拷贝漫画跳转到了其他专题", descriptor.id)
        return parser.decode(response.bodyText(), result.parsedFrame) {
            val title = text()
            title to buildList {
                while (hasRemaining()) {
                    val slug = text()
                    val name = text()
                    val cover = target.resolve(text())?.takeIf {
                        it.isDefaultHttpsPort && descriptor.matchesMediaHost(it.host)
                    }?.toString().orEmpty()
                    add(Card(slug, name, cover))
                }
            }
        } ?: throw SiteException.ParseError("未能识别拷贝漫画专题", descriptor.id)
    }
}
