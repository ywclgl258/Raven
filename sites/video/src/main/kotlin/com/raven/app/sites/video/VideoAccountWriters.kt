package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountField
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.accountFlag
import com.raven.app.core.sitespi.accountObject
import com.raven.app.core.sitespi.cookieRequestHeaders
import com.raven.app.core.sitespi.safeString
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

private fun ajaxHeaders(origin: String, url: String) =
    mapOf("Origin" to origin, "Referer" to url, "X-Requested-With" to "XMLHttpRequest")

internal fun r34vWriter(http: HttpClientAdapter, store: SiteSessionStore) = AccountWriter(
    SiteId.R34V, store, http, R34vSitePlugin.BASE_URL, supports = { item ->
        val path = UrlSanitizer.parseUriOrNull(item.url)?.rawPath.orEmpty()
        item.kind == MediaKind.VIDEO && item.url == R34vSitePlugin.BASE_URL + path &&
            path.startsWith("/video/${item.id}/") && R34vModels.videoIdRegex.find(path)?.groupValues?.get(1) == item.id &&
            path.split('/').none { it == ".." || it == "." }
    },
) { item ->
    val cookies = store.getCookies(site)
    val username = store.getUsername(site)?.takeIf(String::isNotBlank) ?: invalid()
    if (cookies["PHPSESSID"].isNullOrBlank()) invalid()
    val path = item.url.removePrefix(R34vSitePlugin.BASE_URL)
    val html = get(path, cookieRequestHeaders(cookies)).bodyText()
    if (!html.hasR34vLogout()) invalid()
    val doc = Jsoup.parse(html)
    fun hidden(action: String): Boolean {
        val row = doc.select("#${action}_fav_0").singleOrNull() ?: invalid()
        val link = row.select("a[data-video-id]").singleOrNull() ?: invalid()
        if (link.attr("data-video-id") != item.id || link.attr("data-fav-type") != "0") invalid()
        return row.hasClass("hidden")
    }
    val saved = hidden("add")
    if (hidden("delete") == saved) invalid()
    // The site's AJAX client mirrors this nonce in a cookie and in the POST field.
    val csrf = cookies["csrf_token"]?.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString().replace("-", "")
    val headers = ajaxHeaders(R34vSitePlugin.BASE_URL, item.url) + cookieRequestHeaders(cookies + ("csrf_token" to csrf))
    val form = mapOf(
        "mode" to "async", "format" to "json", "video_id" to item.id, "fav_type" to "0", "csrf_token" to csrf,
        "action" to if (saved) "delete_from_favourites" else "add_to_favourites",
    )
    val change = AccountMutation(path, headers = headers, form = form) { it.accountObject()?.safeString("status") == "success" }
    AccountSnapshot("$username:${item.id}", listOf(accountFlag("saved", saved, "收藏", "取消收藏", change)))
}

internal fun hanimeWriter(http: HttpClientAdapter, store: SiteSessionStore) = AccountWriter(
    SiteId.HANIME1, store, http, HanimeSitePlugin.BASE_URL, cookies = true, supports = { item ->
        item.kind == MediaKind.VIDEO && item.id.isNotEmpty() && item.id.all(Char::isDigit) &&
            item.url == "${HanimeSitePlugin.BASE_URL}/watch?v=${item.id}"
    },
) { item ->
    val uid = store.getSecret(site, HanimeAuthProvider.HANIME_USER_ID_KEY) ?: invalid()
    val doc = Jsoup.parse(get("/watch?v=${item.id}").bodyText(), item.url)
    if (HanimeRoutes.extractUserId(doc) != uid) invalid()
    val csrf = doc.select("meta[name=csrf-token]").singleOrNull()?.attr("content")?.takeIf(String::isNotBlank) ?: invalid()
    val headers = ajaxHeaders(HanimeSitePlugin.BASE_URL, item.url) + ("X-CSRF-TOKEN" to csrf)
    fun change(path: String, fields: Map<String, String>) =
        AccountMutation(path, headers = headers, form = fields + ("_token" to csrf), accepted = ::isHanimeMutationAccepted)
    val choices = listOfNotNull(doc.watchLater(uid, item.id, ::change), doc.videoLike(uid, item.id, ::change))
    AccountSnapshot("$uid:${item.id}", choices)
}

private typealias FormAction = (String, Map<String, String>) -> AccountMutation

private fun Document.watchLater(uid: String, id: String, change: FormAction): AccountField? {
    val form = select("form#video-save-form").singleOrNull() ?: return null
    if (form.absUrl("action") != HanimeSitePlugin.BASE_URL + "/save" ||
        select("input#playlist-user-id").singleOrNull()?.attr("value") != uid ||
        select("input#playlist-video-id").singleOrNull()?.attr("value") != id
    ) return null
    val checkbox = select("input.playlist-checkbox#save").singleOrNull()?.takeUnless { it.hasAttr("disabled") } ?: return null
    val saved = checkbox.hasAttr("checked")
    val fields = mapOf("input_id" to "save", "video_id" to id, "user_id" to uid, "is_checked" to (!saved).toString())
    return accountFlag("later", saved, "加入稍后再看", "移出稍后再看", change("/save", fields))
}

private fun Document.videoLike(uid: String, id: String, change: FormAction): AccountField? {
    val form = select("form:has(input[name=like-foreign-id])").singleOrNull { it.absUrl("action") == HanimeSitePlugin.BASE_URL + "/like" }
        ?: return null
    val keys = listOf("like-foreign-id", "like-user-id", "like-status", "unlike-status", "likes-count", "unlikes-count")
    val data = keys.associateWith { key -> form.select("input[name=$key][value]").singleOrNull()?.attr("value") ?: return null }
    if (data["like-foreign-id"] != id || data["like-user-id"] != uid || data["unlike-status"] !in setOf("", "0")) return null
    if (data["like-status"] !in setOf("", "0", "1") || keys.takeLast(2).any { data.getValue(it).toIntOrNull() == null }) return null
    val request = change("/like", data + ("like-is-positive" to "1"))
    return accountFlag("like", data["like-status"] == "1", "喜欢", "取消喜欢", request)
}

private val hanimeAcceptedKeys = setOf("success", "ok", "status", "message")
private val hanimeSuccessStatuses = setOf("ok", "success")

private fun isHanimeMutationAccepted(response: SiteHttpResponse): Boolean {
    val json = response.accountObject() ?: return false
    if (json.isEmpty()) return true
    if (json.keys.any { it !in hanimeAcceptedKeys }) return false
    json["message"]?.let { message ->
        if ((message as? JsonPrimitive)?.isString != true) return false
    }
    val checks = buildList {
        json["success"]?.let { value ->
            val primitive = value as? JsonPrimitive
            add(primitive != null && !primitive.isString && primitive.booleanOrNull == true)
        }
        json["ok"]?.let { value ->
            val primitive = value as? JsonPrimitive
            add(primitive != null && !primitive.isString && primitive.booleanOrNull == true)
        }
        json["status"]?.let { value ->
            val primitive = value as? JsonPrimitive
            add(primitive != null && primitive.isString && primitive.content.lowercase() in hanimeSuccessStatuses)
        }
    }
    return checks.isNotEmpty() && checks.all { it }
}
