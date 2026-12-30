package com.raven.app.core.database.converter

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.TagRef
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Stored values use `kotlinx.serialization` JSON for structured columns
 * and explicit enum names with safe fallbacks for forward schema compatibility.
 */
class RavenTypeConverters {

    // ---- Structured JSON collections & DTOs ----

    fun fromStringList(value: List<String>): String =
        if (value.isEmpty()) "[]" else json.encodeToString(stringListSerializer, value)

    fun toStringList(raw: String): List<String> =
        if (raw.isBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString(stringListSerializer, raw) }.getOrDefault(emptyList())

    fun fromIntList(value: List<Int>): String =
        if (value.isEmpty()) "[]" else json.encodeToString(intListSerializer, value)

    fun toIntList(raw: String): List<Int> =
        if (raw.isBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString(intListSerializer, raw) }.getOrDefault(emptyList())

    fun fromStringMap(value: Map<String, String>): String =
        if (value.isEmpty()) "{}" else json.encodeToString(stringMapSerializer, value)

    fun toStringMap(raw: String): Map<String, String> =
        if (raw.isBlank() || raw == "{}") emptyMap()
        else runCatching { json.decodeFromString(stringMapSerializer, raw) }.getOrDefault(emptyMap())

    fun fromAdvancedSearchFilters(value: AdvancedSearchFilters): String =
        json.encodeToString(AdvancedSearchFilters.serializer(), value)

    fun toAdvancedSearchFilters(raw: String): AdvancedSearchFilters =
        if (raw.isBlank()) AdvancedSearchFilters()
        else runCatching { json.decodeFromString(AdvancedSearchFilters.serializer(), raw) }
            .getOrDefault(AdvancedSearchFilters())

    fun fromMediaItem(value: MediaItem): String =
        json.encodeToString(MediaItem.serializer(), value)

    fun toMediaItem(raw: String): MediaItem =
        runCatching { json.decodeFromString(MediaItem.serializer(), raw) }
            .getOrElse { CORRUPT_MEDIA_ITEM }

    companion object {
        internal val json: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }

        private val stringListSerializer = ListSerializer(String.serializer())
        private val intListSerializer = ListSerializer(Int.serializer())
        private val stringMapSerializer = MapSerializer(String.serializer(), String.serializer())
        private val tagRefListSerializer = ListSerializer(TagRef.serializer())

        internal fun encodeTagRefList(tags: List<TagRef>): String =
            if (tags.isEmpty()) "[]" else json.encodeToString(tagRefListSerializer, tags)

        internal fun decodeTagRefList(raw: String): List<TagRef> =
            if (raw.isBlank() || raw == "[]") emptyList()
            else runCatching { json.decodeFromString(tagRefListSerializer, raw) }.getOrDefault(emptyList())

        internal fun encodeSmartShelfFilterSpec(spec: SmartShelfFilterSpec): String =
            if (spec.isEmpty) "" else json.encodeToString(SmartShelfFilterSpec.serializer(), spec)

        internal fun decodeSmartShelfFilterSpec(raw: String): SmartShelfFilterSpec =
            if (raw.isBlank()) SmartShelfFilterSpec()
            else runCatching { json.decodeFromString(SmartShelfFilterSpec.serializer(), raw) }
                .getOrElse { SmartShelfFilterSpec() }

        private val CORRUPT_MEDIA_ITEM: MediaItem = MediaItem(
            siteId = com.raven.app.core.model.SiteId.LOCAL,
            id = "__corrupt__",
            url = "",
            kind = MediaKind.COMIC,
            title = "损坏条目",
        )
    }
}
