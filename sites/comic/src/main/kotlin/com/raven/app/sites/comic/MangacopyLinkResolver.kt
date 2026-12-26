package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/** Link canonicalization and routing for the CopyManga plugin. */
internal class MangacopyLinkResolver(
    private val descriptor: SiteDescriptor,
    private val extractPathWord: (String) -> String?,
    private val parseChapterUuid: (String) -> String?,
) : LinkResolver {

    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        parsed.topicSlug()?.let { return "${descriptor.baseUrl}/topic/$it" }
        val id = extractPathWord(parsed.toString()) ?: return null
        val uuid = parseChapterUuid(parsed.toString())
        val base = "${descriptor.baseUrl}/comic/$id"
        return when {
            parsed.fragment.equals("chapters", ignoreCase = true) -> "$base#chapters"
            uuid != null -> "$base/chapter/$uuid"
            else -> base
        }
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        parsed.topicSlug()?.let { slug ->
            return ResolvedLink.Feed(FeedRequest(SiteId.MANGACOPY, section = "topic", category = slug))
        }
        val id = extractPathWord(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.MANGACOPY,
                    section = "chapters",
                    category = id,
                ),
            )
        }
        val uuid = parseChapterUuid(parsed.toString())
        val canonical = if (uuid != null) "${descriptor.baseUrl}/comic/$id/chapter/$uuid" else "${descriptor.baseUrl}/comic/$id"
        val itemId = if (uuid != null) "$id:$uuid" else id
        return ResolvedLink.Gallery(SiteId.MANGACOPY, itemId, canonical)
    }
}
