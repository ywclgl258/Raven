package com.raven.app.core.sitespi

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.accountSection
import kotlinx.serialization.json.JsonObject

val copyAccountSections = listOf(
    accountSection("bookshelf", "原站书架", SiteAccountList.BOOKSHELF),
    accountSection("reading-history", "原站阅读历史", SiteAccountList.HISTORY),
)

suspend fun readCopyAccountList(
    store: SiteSessionStore?,
    http: HttpClientAdapter,
    hosts: List<String>,
    section: SiteSectionSpec,
    request: FeedRequest,
    resource: String,
    headers: (String) -> Map<String, String>,
    parse: (JsonObject) -> MediaItem?,
): FeedPage {
    val site = request.siteId
    val token = store?.getBearerToken(site)?.takeIf(String::isNotBlank)
        ?: throw SiteException.AuthRequired(siteId = site)
    // Header construction initializes the stable device identity before we pin the epoch.
    val signed = headers(token)
    return store.readAccount(site) { epoch ->
        if (store.getBearerToken(site) != token) throw SiteException.Cancelled(siteId = site)
        val action = if (section.accountList == SiteAccountList.HISTORY) "browse" else "collect"
        val offset = pageOffset(request.page, 21)
        val urls = hosts.take(3).map { "https://$it/api/v3/member/$action/$resource?limit=21&offset=$offset" }
        val root = store.accountJson(http, site, epoch, urls, signed)
        fun invalid(): Nothing = throw SiteException.ParseError("原站书架或历史记录的格式已变化", site)
        val code = root.safeInt("code") ?: invalid()
        if (code == 401) store.rejectSession(site, epoch)
        CopyAppProtocol.parseApiErrorOrNull(code, "", site)?.let { throw it }
        val data = root.safeObject("results") ?: invalid()
        val rows = data.safeArray("list") ?: invalid()
        val total = data.safeInt("total")?.takeIf { it >= 0 } ?: invalid()
        if ((data.safeInt("offset")?.toLong() ?: offset) != offset || (rows.isEmpty() && offset < total)) invalid()
        val items = rows.mapNotNull { row ->
            (row as? JsonObject)?.let(parse)?.takeIf { it.id.isNotBlank() && it.siteId == site }
        }.distinctBy { it.id }
        if (items.isEmpty() && rows.isNotEmpty()) invalid()
        val more = offset + rows.size < total
        FeedPage(
            items, nextPage = (request.page + 1).takeIf { more }, hasMore = more,
            totalCount = total, title = section.title,
        )
    }
}
