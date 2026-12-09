package com.raven.app.core.database.converter

import androidx.room.TypeConverter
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
 * Room [TypeConverter] registry backed by `kotlinx.serialization` JSON for structured columns
 * and explicit enum names with safe fallbacks for forward schema compatibility.
 */
class RavenTypeConverters {

    // ---- Structured JSON collections & DTOs ----

    @TypeConverter
    fun fromStringList(value: List<String>): String =
        if (value.isEmpty()) "[]" else json.encodeToString(stringListSerializer, value)

    @TypeConverter
    fun toStringList(raw: String): List<String> =
        if (raw.isBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString(stringListSerializer, raw) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromIntList(value: List<Int>): String =
        if (value.isEmpty()) "[]" else json.encodeToString(intListSerializer, value)

    @TypeConverter
    fun toIntList(raw: String): List<Int> =
        if (raw.isBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString(intListSerializer, raw) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromStringMap(value: Map<String, String>): String =
        if (value.isEmpty()) "{}" else json.encodeToString(stringMapSerializer, value)

    @TypeConverter
    fun toStringMap(raw: String): Map<String, String> =
        if (raw.isBlank() || raw == "{}") emptyMap()
        else runCatching { json.decodeFromString(stringMapSerializer, raw) }.getOrDefault(emptyMap())

    @TypeConverter
    fun fromAdvancedSearchFilters(value: AdvancedSearchFilters): String =
        json.encodeToString(AdvancedSearchFilters.serializer(), value)

    @TypeConverter
    fun toAdvancedSearchFilters(raw: String): AdvancedSearchFilters =
        if (raw.isBlank()) AdvancedSearchFilters()
        else runCatching { json.decodeFromString(AdvancedSearchFilters.serializer(), raw) }
            .getOrDefault(AdvancedSearchFilters())

    @TypeConverter
    fun fromMediaItem(value: MediaItem): String =
        json.encodeToString(MediaItem.serializer(), value)

    @TypeConverter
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
