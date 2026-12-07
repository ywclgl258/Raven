package com.raven.app.sites.novel

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.safeObject(key: String): JsonObject? =
    (this[key] as? JsonObject)

internal fun JsonObject.safeArray(key: String): JsonArray? =
    (this[key] as? JsonArray)

internal fun JsonObject.safeString(key: String): String {
    val el = this[key] ?: return ""
    if (el is JsonNull) return ""
    return (el as? JsonPrimitive)?.content?.trim().orEmpty()
}

internal fun JsonObject.safeInt(key: String, fallback: Int? = null): Int? {
    val prim = this[key] as? JsonPrimitive ?: return fallback
    return prim.intOrNull ?: prim.content.trim().toIntOrNull() ?: fallback
}

internal fun JsonObject.safeLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return prim.longOrNull ?: prim.content.trim().toLongOrNull()
}

internal fun JsonObject.safeBool(key: String, fallback: Boolean = false): Boolean {
    val prim = this[key] as? JsonPrimitive ?: return fallback
    prim.booleanOrNull?.let { return it }
    return when (prim.content.trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> fallback
    }
}
