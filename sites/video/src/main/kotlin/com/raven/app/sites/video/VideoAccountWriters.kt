package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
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
    val state = parseR34vFavouriteState(html)
    if (state == null || state.first != item.id) invalid()
    val saved = state.second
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

private fun parseR34vFavouriteState(html: String): Pair<String, Boolean>? =
    RustParsers.request(429, { int(6); text(html) }) { text() to flag() }

internal fun hanimeWriter(http: HttpClientAdapter, store: SiteSessionStore) = AccountWriter(
    SiteId.HANIME1, store, http, HanimeSitePlugin.BASE_URL, cookies = true, supports = { item ->
        item.kind == MediaKind.VIDEO && item.id.isNotEmpty() && item.id.all(Char::isDigit) &&
            item.url == "${HanimeSitePlugin.BASE_URL}/watch?v=${item.id}"
    },
) { item ->
    val uid = store.getSecret(site, HanimeAuthProvider.HANIME_USER_ID_KEY) ?: invalid()
    val html = get("/watch?v=${item.id}").bodyText()
    val page = RustParsers.request(429, { int(7); text(html) }) {
        val user = HanimeRoutes.userIdFromHref(text())
        val csrf = text()
        val later = if (flag()) {
            val owner = text()
            val video = text()
            flag().takeIf { owner == uid && video == item.id }
        } else null
        val likes = if (flag()) likeKeys.associateWith { text() } else null
        HanimeWatch(user, csrf, later, likes)
    }
    if (page == null || page.user != uid || page.csrf.isBlank()) invalid()
    val csrf = page.csrf
    val headers = ajaxHeaders(HanimeSitePlugin.BASE_URL, item.url) + ("X-CSRF-TOKEN" to csrf)
    fun change(path: String, fields: Map<String, String>) =
        AccountMutation(path, headers = headers, form = fields + ("_token" to csrf), accepted = ::isHanimeMutationAccepted)
    val choices = listOfNotNull(page.watchLater(uid, item.id, ::change), page.videoLike(uid, item.id, ::change))
    AccountSnapshot("$uid:${item.id}", choices)
}

private typealias FormAction = (String, Map<String, String>) -> AccountMutation

private val likeKeys = listOf("like-foreign-id", "like-user-id", "like-status", "unlike-status", "likes-count", "unlikes-count")

private class HanimeWatch(
    val user: String?,
    val csrf: String,
    val later: Boolean?,
    val likes: Map<String, String>?,
)

private fun HanimeWatch.watchLater(uid: String, id: String, change: FormAction): AccountField? {
    val saved = later ?: return null
    val fields = mapOf("input_id" to "save", "video_id" to id, "user_id" to uid, "is_checked" to (!saved).toString())
    return accountFlag("later", saved, "加入稍后再看", "移出稍后再看", change("/save", fields))
}

private fun HanimeWatch.videoLike(uid: String, id: String, change: FormAction): AccountField? {
    val data = likes ?: return null
    if (data["like-foreign-id"] != id || data["like-user-id"] != uid || data["unlike-status"] !in setOf("", "0")) return null
    if (data["like-status"] !in setOf("", "0", "1") || likeKeys.takeLast(2).any { data.getValue(it).toIntOrNull() == null }) return null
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
