package com.raven.app.core.sitespi

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonNull

fun copyShelfWriter(
    site: SiteId,
    store: SiteSessionStore?,
    http: HttpClientAdapter,
    host: String,
    webPrefix: String,
    headers: (String) -> Map<String, String>,
    book: Boolean = false,
): AccountWriter? {
    if (store == null) return null
    val kind = if (book) MediaKind.NOVEL else MediaKind.SERIAL_COMIC
    val resource = if (book) "book" else "comic"
    val detail = if (book) "book" else "comic2"
    return AccountWriter(site, store, http, "https://$host", supports = { item ->
        item.kind == kind && item.id.length in 1..200 && item.id.all { it.isLetterOrDigit() || it in "_-" } &&
            item.url.trimEnd('/') == "$webPrefix/${item.id}"
    }) { item ->
        val token = store.getBearerToken(site)?.takeIf(String::isNotBlank) ?: invalid()
        val path = "/api/v3/$detail/${HtmlUrlCleaner.encodePathSegment(item.id)}"
        suspend fun results(suffix: String) = getObject("$path$suffix?platform=3", headers(token))
            .takeIf { it.safeInt("code") == 200 }?.safeObject("results") ?: invalid()

        val work = results("").safeObject(resource) ?: invalid()
        if (work.safeString("path_word") != item.id) invalid()
        val uuid = work.safeString("uuid").takeIf(String::isNotBlank) ?: invalid()
        val query = results("/query")
        if (query.safeString("is_login") !in setOf("true", "1")) invalid()
        // collect is a nullable membership record, not a popularity count. Missing is unknown.
        val saved = when {
            query["collect"] == JsonNull -> false
            query.safeLong("collect") != null -> true
            else -> invalid()
        }
        val request = AccountMutation(
            "/api/v3/member/collect/$resource", headers = headers(token),
            form = mapOf("${resource}_id" to uuid, "is_collect" to if (saved) "0" else "1"),
        ) { it.accountObject()?.safeInt("code") == 200 }
        AccountSnapshot(uuid, listOf(accountFlag("shelf", saved, "加入书架", "移出书架", request)))
    }
}
