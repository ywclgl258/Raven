package com.raven.app.core.database.datastore

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.model.DownloadViewPreferences
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

internal object SettingsSerialization {
    private val json = RavenTypeConverters.json
    private val stringListSerializer = ListSerializer(String.serializer())
    private val stringMapSerializer = MapSerializer(String.serializer(), String.serializer())

    fun decodeStringSet(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            json.decodeFromString(stringListSerializer, raw)
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toSet()
        }.getOrDefault(emptySet())
    }

    fun encodeStringSet(values: Set<String>): String =
        json.encodeToString(stringListSerializer, values.toList().sorted())

    fun encodeSiteIdList(siteIds: List<SiteId>): String =
        if (siteIds.isEmpty()) "[]"
        else json.encodeToString(stringListSerializer, siteIds.map { it.value })

    fun decodeSiteIdList(raw: String?): List<SiteId> {
        if (raw.isNullOrBlank() || raw == "[]") return emptyList()
        val trimmed = raw.trim()
        if (trimmed.startsWith('[')) {
            return runCatching {
                json.decodeFromString(stringListSerializer, trimmed).mapNotNull(::decodeSiteId)
            }.getOrDefault(emptyList())
        }
        // Older clients stored comma-separated site IDs.
        return trimmed.split(',').mapNotNull(::decodeSiteId)
    }

    fun decodeSiteId(raw: String?): SiteId? = raw?.trim()?.takeIf(String::isNotEmpty)?.let(SiteId::of)

    fun encodeDownloadView(view: DownloadViewPreferences): String = json.encodeToString(view)

    fun decodeDownloadView(raw: String?): DownloadViewPreferences =
        raw?.takeUnless(String::isBlank)?.let { decodeJson<DownloadViewPreferences>(it) } ?: DownloadViewPreferences()

    fun encodeExploreFilter(filter: ExploreFilterState): String = json.encodeToString(filter)

    fun decodeExploreFilter(raw: String): ExploreFilterState? {
        if (raw.isBlank()) return null
        return decodeJson<ExploreFilterState>(raw)?.takeUnless { it.isEmpty }
    }

    fun encodeWebDavAutoSyncState(state: WebDavAutoSyncState): String = json.encodeToString(state)

    fun decodeWebDavAutoSyncState(raw: String?): WebDavAutoSyncState =
        raw?.let { decodeJson<WebDavAutoSyncState>(it) } ?: WebDavAutoSyncState()

    fun encodeNovelTypography(settings: NovelTypographySettings): String =
        json.encodeToString(settings.sanitized())

    fun decodeNovelTypography(raw: String?): NovelTypographySettings =
        raw?.takeUnless(String::isBlank)?.let { decodeJson<NovelTypographySettings>(it)?.sanitized() }
            ?: NovelTypographySettings()

    fun parseStorageLocationOrNull(raw: String?): StorageLocation? {
        val name = raw?.trim() ?: return null
        return StorageLocation.entries.firstOrNull { it.name == name }
    }

    fun decodeThemeMode(raw: String?): ThemeMode? = ThemeMode.entries.firstOrNull { it.name == raw }

    fun encodeLegacyPortableSettings(values: Map<String, String>): String =
        json.encodeToString(stringMapSerializer, values)

    fun decodeLegacyPortableSettings(raw: String?): Map<String, String> = try {
        raw?.let { json.decodeFromString(stringMapSerializer, it) }.orEmpty()
    } catch (error: SerializationException) {
        RavenLog.w("SettingsDataStore", "Ignoring malformed legacy portable settings", error)
        emptyMap()
    }

    private inline fun <reified T> decodeJson(raw: String): T? =
        runCatching { json.decodeFromString<T>(raw) }.getOrNull()
}
