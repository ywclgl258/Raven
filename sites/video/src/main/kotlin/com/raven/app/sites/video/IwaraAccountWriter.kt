package com.raven.app.sites.video

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.accountFlag
import com.raven.app.core.sitespi.accountObject
import com.raven.app.core.sitespi.safeBoolOrNull
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private val mediaPaths = mapOf(MediaKind.VIDEO to "video", MediaKind.PHOTO to "image")

internal fun iwaraWriter(http: HttpClientAdapter, store: SiteSessionStore) = AccountWriter(
    SiteId.IWARA, store, http, IwaraSitePlugin.API_BASE, supports = { item ->
        val path = mediaPaths[item.kind]
        path != null && item.url.startsWith(IwaraSitePlugin.BASE_URL + "/") &&
            item.id.isNotBlank() && IwaraLinkResolver.extractMediaId(item.url, path) == item.id
    },
) { item ->
    val token = store.getBearerToken(site)?.takeIf(String::isNotBlank) ?: invalid()
    val headers = mapOf("Authorization" to "Bearer $token", "Origin" to IwaraSitePlugin.BASE_URL, "x-site" to "www.iwara.tv")
    val path = "/${mediaPaths.getValue(item.kind)}/${item.id}"
    val (meObj, work) = coroutineScope {
        val meDeferred = async { getObject("/user", headers) }
        val workDeferred = async { getObject(path, headers) }
        meDeferred.await() to workDeferred.await()
    }
    val me = meObj.safeObject("user")?.safeString("id")?.takeIf(String::isNotBlank) ?: invalid()
    if (work.safeString("id") != item.id) invalid()
    val user = work.safeObject("user") ?: invalid()
    val author = user.safeString("id").takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() || c in "-_" } } ?: invalid()
    val name = user.safeString("name").take(60).ifBlank { author }
    fun change(path: String, active: Boolean) = AccountMutation(
        path, if (active) SiteHttpMethod.DELETE else SiteHttpMethod.POST, headers,
    ) { it.code == 204 || it.body.isEmpty() || it.accountObject()?.let { json -> "error" !in json } == true }
    val fields = buildList {
        user.safeBoolOrNull("following")?.takeIf { author != me }?.let {
            add(accountFlag("following", it, "关注 $name", "取消关注 $name", change("/user/$author/followers", it)))
        }
        work.safeBoolOrNull("liked")?.let {
            add(accountFlag("liked", it, "喜欢作品", "取消喜欢作品", change("$path/like", it)))
        }
    }
    AccountSnapshot("$me:$author:${item.id}", fields)
}
