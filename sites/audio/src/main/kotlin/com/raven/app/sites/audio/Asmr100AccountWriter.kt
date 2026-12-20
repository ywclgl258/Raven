package com.raven.app.sites.audio

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountChoice
import com.raven.app.core.sitespi.AccountField
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun MediaItem.workNumber() = extra[Asmr100Parsers.EXTRA_API_ID]?.toIntOrNull()?.takeIf { it > 0 }

internal fun listeningWriter(http: HttpClientAdapter, store: SiteSessionStore) = AccountWriter(
    SiteId.ASMR100, store, http, Asmr100SitePlugin.API_BASE, supports = { item ->
        item.kind == MediaKind.AUDIO && item.workNumber() != null &&
            item.url == "${Asmr100SitePlugin.BASE_URL}/work/${item.id}"
    },
) { item ->
    val token = store.getBearerToken(site)?.takeIf(String::isNotBlank) ?: invalid()
    val headers = mapOf("Authorization" to "Bearer $token")
    val id = item.workNumber() ?: invalid()
    val (me, work) = coroutineScope {
        val meDeferred = async { getObject("/api/auth/me", headers) }
        val workDeferred = async { getObject("/api/work/$id", headers) }
        meDeferred.await() to workDeferred.await()
    }
    val name = (me.safeObject("user") ?: me).safeString("name")
    if (name.isBlank() || name != store.getUsername(site)) invalid()
    if (work.safeInt("id") != id || Asmr100Parsers.workItemFromJson(work)?.id != item.id) invalid()
    val current = if (work["progress"] == JsonNull) "" else work.safeString("progress").takeIf { it in listeningStates } ?: invalid()
    val choices = listeningStates.map { (key, label) ->
        val body = buildJsonObject {
            put("work_id", id)
            put("progress", key)
            work["userRating"]?.let { put("rating", it) }
            work["review_text"]?.let { put("review_text", it) }
        }
        AccountChoice(key, "设为$label", AccountMutation("/api/review?progressOnly=true", SiteHttpMethod.PUT, headers, json = body))
    }
    val field = AccountField("progress", current, listeningStates[current] ?: "未标记", choices)
    AccountSnapshot("$name:$id", listOf(field))
}
