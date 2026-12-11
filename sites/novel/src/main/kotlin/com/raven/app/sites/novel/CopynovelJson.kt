package com.raven.app.sites.novel

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.safeInt(key: String, fallback: Int? = null): Int? {
    val prim = this[key] as? JsonPrimitive ?: return fallback
    return prim.intOrNull ?: prim.content.trim().toIntOrNull() ?: fallback
}

internal fun JsonObject.safeLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return prim.longOrNull ?: prim.content.trim().toLongOrNull()
}
