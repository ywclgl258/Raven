package com.raven.app.core.sitespi

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Tolerant JSON accessors shared by every site plugin.
 *
 * Before this file `:sites:comic`, `:sites:novel` and `:sites:audio` each carried its own
 * near-identical copy, and the copies had drifted apart. Divergent semantics that are still
 * needed per site stay local; only the equivalent ones live here.
 */

/** Primitive content of this element, or `null` when absent, JSON `null`, or not a primitive. */
fun JsonElement?.safePrimitiveContent(): String? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

/** Trimmed primitive text for [name]; `""` when absent, JSON `null`, or not a primitive. */
fun JsonObject.safeString(name: String): String = this[name].safePrimitiveContent()?.trim().orEmpty()

/** Untrimmed primitive text for [name]; `null` when absent, JSON `null`, or not a primitive. */
fun JsonObject.stringOrNull(name: String): String? = this[name].safePrimitiveContent()

fun JsonObject.safeInt(name: String): Int? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull

fun JsonObject.safeLong(name: String): Long? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull

fun JsonObject.safeDouble(name: String): Double? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull

/** Lenient boolean: accepts JSON booleans plus `"true"/"1"/"false"/"0"` strings. */
fun JsonObject.safeBool(name: String, fallback: Boolean = false): Boolean {
    val prim = this[name] as? JsonPrimitive ?: return fallback
    prim.booleanOrNull?.let { return it }
    return when (prim.content.trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> fallback
    }
}

/** Strict nullable boolean for [name]: only JSON `true`/`false`, otherwise `null`. */
fun JsonObject.safeBoolOrNull(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.booleanOrNull

fun JsonObject.safeObject(name: String): JsonObject? = this[name] as? JsonObject

fun JsonObject.safeArray(name: String): JsonArray? = this[name] as? JsonArray
