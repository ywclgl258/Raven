package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

internal fun relamanhuaLinkResolver(plugin: RelamanhuaSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        val pathWord = plugin.extractPathWord(parsed.toString()) ?: return null
        val uuid = plugin.parseChapterUuid(parsed.toString())
        return when {
            parsed.fragment.equals("chapters", ignoreCase = true) ->
                "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord#chapters"
            uuid != null ->
                "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
            else ->
                "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        }
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        val pathWord = plugin.extractPathWord(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.RELAMANHUA,
                    section = "chapters",
                    category = pathWord,
                ),
            )
        }
        val uuid = plugin.parseChapterUuid(parsed.toString())
        val canonical = if (uuid != null) {
            "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
        } else {
            "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        }
        val itemId = if (uuid != null) "$pathWord:$uuid" else pathWord
        return ResolvedLink.Gallery(SiteId.RELAMANHUA, itemId, canonical)
    }
}
