package com.raven.app.feature.settings

import com.raven.app.core.sitespi.AuthMode
import com.raven.app.feature.settings.auth.CHALLENGE_HOST
import com.raven.app.feature.settings.auth.SiteAuthPolicy
import com.raven.app.feature.settings.auth.normalizeAuthHosts
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal const val MAX_COOKIE_EXPORT_BYTES = 1024 * 1024

/** Only an explicitly pasted header may lack origin information. Never parse a jar as a header. */
internal fun SiteAccountUiState.parseBrowserCookies(raw: String, fromFile: Boolean = false): Map<String, String> {
    require(raw.length <= MAX_COOKIE_EXPORT_BYTES) { "Cookie 内容过大，请只导出本站数据" }
    val text = raw.removePrefix("\uFEFF").trim()
    val names = requiredCookieNames + optionalCookieNames
    val records = when {
        text.startsWith('[') || text.startsWith('{') -> jsonCookies(text)
        text.startsWith('#') || text.lineSequence().any { line -> line.count { it == '\t' } >= 6 } ->
            text.lineSequence().mapNotNull(::netscapeCookie)
        else -> return if (fromFile) emptyMap() else SiteAuthPolicy.parseAndFilterCookies(listOf(text), names)
    }
    val hosts = normalizeAuthHosts((authMode as? AuthMode.WebViewCookie)?.allowedHosts ?: site?.allHosts.orEmpty()) - CHALLENGE_HOST
    val now = System.currentTimeMillis() / 1000
    return records.filter { cookie ->
        cookie.domain.removePrefix(".").lowercase() in hosts && cookie.name in names &&
            SiteAuthPolicy.isSafeCookieValue(cookie.value) &&
            (cookie.expires in -1L..0L || cookie.expires > now)
    }.associate { it.name to it.value }
}

private data class BrowserCookie(val domain: String, val name: String, val value: String, val expires: Long)

private fun netscapeCookie(line: String): BrowserCookie? {
    val fields = line.removePrefix("#HttpOnly_").split('\t', limit = 7)
    if (fields.size != 7 || fields[0].startsWith('#') || fields[2] != "/") return null
    return BrowserCookie(fields[0], fields[5], fields[6], fields[4].toLongOrNull() ?: return null)
}

private fun jsonCookies(text: String): Sequence<BrowserCookie> {
    val root = try {
        Json.parseToJsonElement(text)
    } catch (_: SerializationException) {
        throw IllegalArgumentException("Cookie JSON 格式无效，请重新导出")
    }
    val entries = if (root is JsonObject) root["cookies"] else root
    require(entries is JsonArray) { "请选择浏览器导出的 Cookie 数组或 cookies 文件" }
    return entries.asSequence().filterIsInstance<JsonObject>().mapNotNull { entry ->
        fun field(key: String) = (entry[key] as? JsonPrimitive)?.contentOrNull
        if (field("path")?.let { it != "/" } == true) return@mapNotNull null
        val expiry = field("expirationDate") ?: field("expires") ?: "0"
        BrowserCookie(
            domain = field("domain") ?: return@mapNotNull null,
            name = field("name") ?: return@mapNotNull null,
            value = field("value") ?: return@mapNotNull null,
            expires = expiry.toDoubleOrNull()?.takeIf(Double::isFinite)?.toLong() ?: return@mapNotNull null,
        )
    }
}
