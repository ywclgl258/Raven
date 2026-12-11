package com.raven.app.sites.audio

import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Payload sniffing and locale-name resolution for ASMR Online responses. */
internal object Asmr100Json {
    fun looksLikeJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }
}

internal fun JsonObject.i18nName(localeKey: String): String? {
    val node = this[localeKey] ?: return null
    val raw = when (node) {
        is JsonObject -> node.stringOrNull("name")
        is JsonPrimitive -> if (node.content == "null") null else node.content
        else -> null
    }
    return raw?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
}
