package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.sitespi.HtmlUrlCleaner

/**
 * Jable feed URL construction, titles, and video-id extraction.
 */
internal object JableRoutes {
    fun resolveFeedUrl(request: FeedRequest, baseUrl: String = JableSitePlugin.BASE_URL): String {
        val base = baseUrl.trimEnd('/')
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val category = request.category?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()

        if (query.isNotEmpty()) {
            val encoded = HtmlUrlCleaner.encodeQueryParam(query)
            val sortSuffix = if (request.sort == FeedSort.POPULAR || request.sort == FeedSort.VIEWS) {
                "-hits"
            } else {
                "-time"
            }
            val path = if (page <= 1) {
                "/vodsearch/$encoded$sortSuffix----------/"
            } else {
                "/vodsearch/$encoded$sortSuffix-----$page---/"
            }
            return "$base$path"
        }
        if (category.isNotEmpty()) {
            return paged("$base/vodtype/$category/", page)
        }
        if (section == "hot" || (section.isEmpty() && request.sort == FeedSort.POPULAR)) {
            return paged("$base/label/hot/", page)
        }
        if (section.startsWith("c") && section.drop(1).all(Char::isDigit) && section.length > 1) {
            return paged("$base/vodtype/${section.drop(1)}/", page)
        }
        val labelKey = section.ifBlank { "new" }
        return paged("$base/label/$labelKey/", page)
    }

    private fun paged(url: String, page: Int): String =
        if (page <= 1) url else "${url.trimEnd('/')}/page/$page/"

    fun feedTitle(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) return query
        val cat = request.category?.trim().orEmpty()
        if (cat.isNotEmpty()) {
            return JableSitePlugin.DESCRIPTOR.sections.firstOrNull { it.category == cat || it.id == "c$cat" }?.title ?: "分类"
        }
        val sec = request.section?.trim().orEmpty()
        return JableSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: "最近更新"
    }

    fun extractVideoId(raw: String, baseUrl: String = JableSitePlugin.BASE_URL): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${baseUrl.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!JableSitePlugin.DESCRIPTOR.matchesHost(host)) return null
        return JableModels.playPathRegex.find(uri.rawPath.orEmpty())?.groupValues?.get(1)
    }
}
