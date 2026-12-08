package com.raven.app.sites.audio

import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Shared JSON access helpers and lightweight payload sniffing for ASMR Online responses. */
internal object Asmr100Json {
    fun looksLikeJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }
}

internal fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

internal fun JsonObject.intField(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.longField(name: String): Long? =
    (this[name] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.doubleField(name: String): Double? =
    (this[name] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.booleanField(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.arrayField(name: String): JsonArray? =
    this[name] as? JsonArray

internal fun JsonObject.jsonArrayField(name: String): JsonArray? =
    this[name] as? JsonArray

internal fun JsonObject.jsonObjectField(name: String): JsonObject? =
    this[name] as? JsonObject

internal fun JsonObject.i18nName(localeKey: String): String? {
    val node = this[localeKey] ?: return null
    val raw = when (node) {
        is JsonObject -> node.stringField("name")
        is JsonPrimitive -> if (node.content == "null") null else node.content
        else -> null
    }
    return raw?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
}
