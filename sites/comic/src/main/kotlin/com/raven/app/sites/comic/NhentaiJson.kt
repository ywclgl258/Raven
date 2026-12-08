package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
internal fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray
internal fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.takeUnless { this is JsonNull }?.contentOrNull

internal fun JsonElement.asObjectOrThrow(message: String): JsonObject =
    (this as? JsonObject) ?: throw SiteException.ParseError(message, siteId = SiteId.NHENTAI)

internal fun JsonObject.stringOrEmpty(key: String): String =
    this[key]?.stringOrNull().orEmpty()

internal fun JsonObject.intOrZero(key: String): Int {
    val prim = this[key] as? JsonPrimitive ?: return 0
    if (prim is JsonNull) return 0
    return prim.intOrNull ?: prim.contentOrNull?.toIntOrNull() ?: 0
}

internal fun JsonObject.longOrNull(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.longOrNull ?: prim.contentOrNull?.toLongOrNull()
}
