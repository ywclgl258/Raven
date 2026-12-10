package com.raven.app.feature.settings.auth

import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.SiteHttpMethod
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl

private val CHALLENGE_MARKERS = listOf(
    "just a moment",
    "cf-challenge",
    "challenge-platform",
    "turnstile",
    "请稍候",
)

internal fun originOf(url: HttpUrl): String =
    if (url.port == HttpUrl.defaultPort(url.scheme)) {
        "${url.scheme}://${url.host}"
    } else {
        "${url.scheme}://${url.host}:${url.port}"
    }

internal fun looksLikeChallengeHtml(html: String): Boolean =
    CHALLENGE_MARKERS.any { marker -> html.contains(marker, ignoreCase = true) }

internal fun buildSameOriginFetchScript(token: String, request: ChallengeBrowserRequest): String {
    val headers = linkedMapOf<String, String>().apply {
        putAll(request.headers)
        val contentType = request.contentType?.takeIf { it.isNotBlank() }
        if (contentType != null && keys.none { it.equals("Content-Type", ignoreCase = true) }) {
            put("Content-Type", contentType)
        }
    }
    val tokenLiteral = Json.encodeToString(String.serializer(), token)
    val urlLiteral = Json.encodeToString(String.serializer(), request.url)
    val methodLiteral = Json.encodeToString(String.serializer(), request.method.name)
    val headersLiteral = JsonObject(headers.mapValues { JsonPrimitive(it.value) }).toString()
    val requestBody = request.body
    val bodyLiteral = if (request.method != SiteHttpMethod.GET && requestBody != null) {
        Json.encodeToString(String.serializer(), requestBody)
    } else {
        "null"
    }

    return """
        (async function(){
          const __token = $tokenLiteral;
          const __url = $urlLiteral;
          try {
            const init = { method: $methodLiteral, credentials: "include", headers: $headersLiteral };
            const __body = $bodyLiteral;
            if (__body !== null) init.body = __body;
            const res = await fetch(__url, init);
            const text = await res.text();
            window.__ravenFetch.complete(__token, JSON.stringify({
              code: res.status,
              finalUrl: res.url || __url,
              cfMitigated: res.headers.get("cf-mitigated") || "",
              contentType: res.headers.get("content-type") || "",
              body: text
            }));
          } catch (e) {
            window.__ravenFetch.complete(__token, JSON.stringify({ error: String(e) }));
          }
        })();
    """.trimIndent()
}

internal fun parseFetchBridgePayload(payload: String, fallbackUrl: String): ChallengeHtmlFetch? {
    val obj = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
    val error = obj["error"]?.jsonPrimitive?.contentOrNull
    if (!error.isNullOrBlank()) return null
    val code = obj["code"]?.jsonPrimitive?.intOrNull ?: return null
    val finalUrl = obj["finalUrl"]?.jsonPrimitive?.contentOrNull?.ifBlank { fallbackUrl } ?: fallbackUrl
    val body = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val headers = buildMap {
        obj["cfMitigated"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            put("cf-mitigated", listOf(it))
        }
        obj["contentType"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            put("content-type", listOf(it))
        }
    }
    return ChallengeHtmlFetch(code = code, finalUrl = finalUrl, html = body, headers = headers)
}
