package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.datastore.SettingsDataStore.Keys
import com.raven.app.core.model.SiteId
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

private val json = RavenTypeConverters.json
private val siteOpenCountsSerializer = MapSerializer(String.serializer(), Int.serializer())
private val sectionOpenCountsSerializer = MapSerializer(
    String.serializer(),
    MapSerializer(String.serializer(), Int.serializer()),
)

internal fun incrementSiteOpenIfAllowed(prefs: MutablePreferences, siteId: SiteId) {
    if (isIncognito(prefs, siteId)) return
    val current = decodeSiteOpenCounts(prefs[Keys.SITE_OPEN_COUNTS]).toMutableMap()
    val prev = current[siteId] ?: 0
    current[siteId] = (prev + 1).coerceAtLeast(1)
    prefs[Keys.SITE_OPEN_COUNTS] = encodeSiteOpenCounts(current)
}

internal fun incrementSectionOpenIfAllowed(prefs: MutablePreferences, siteId: SiteId, sectionId: String) {
    if (isIncognito(prefs, siteId)) return
    val outer = decodeSectionOpenCounts(prefs[Keys.SECTION_OPEN_COUNTS])
        .mapValues { (_, inner) -> inner.toMutableMap() }
        .toMutableMap()
    val inner = outer.getOrPut(siteId) { LinkedHashMap() }
    val prev = inner[sectionId] ?: 0
    inner[sectionId] = (prev + 1).coerceAtLeast(1)
    prefs[Keys.SECTION_OPEN_COUNTS] = encodeSectionOpenCounts(outer)
}

private fun isIncognito(prefs: Preferences, siteId: SiteId): Boolean =
    prefs[Keys.INCOGNITO_MODE] == true || siteId.value in prefs[Keys.INCOGNITO_SITE_IDS].orEmpty()

internal fun encodeSiteOpenCounts(counts: Map<SiteId, Int>): String =
    if (counts.isEmpty()) "{}"
    else json.encodeToString(
        siteOpenCountsSerializer,
        counts.entries
            .filter { (_, v) -> v > 0 }
            .associate { (k, v) -> k.value to v },
    )

internal fun decodeSiteOpenCounts(raw: String?): Map<SiteId, Int> {
    if (raw.isNullOrBlank() || raw == "{}") return emptyMap()
    return runCatching {
        json.decodeFromString(siteOpenCountsSerializer, raw)
            .entries
            .mapNotNull { (k, v) ->
                val clean = k.trim()
                if (clean.isNotEmpty() && v > 0) SiteId.of(clean) to v else null
            }
            .toMap()
    }.getOrDefault(emptyMap())
}

internal fun encodeSectionOpenCounts(counts: Map<SiteId, Map<String, Int>>): String =
    if (counts.isEmpty()) "{}"
    else json.encodeToString(
        sectionOpenCountsSerializer,
        counts.entries
            .mapNotNull { (siteId, inner) ->
                val filtered = inner.entries
                    .mapNotNull { (sec, cnt) ->
                        val cleanSec = sec.trim()
                        if (cleanSec.isNotEmpty() && cnt > 0) cleanSec to cnt else null
                    }
                    .toMap()
                if (filtered.isNotEmpty()) siteId.value to filtered else null
            }
            .toMap(),
    )

internal fun decodeSectionOpenCounts(raw: String?): Map<SiteId, Map<String, Int>> {
    if (raw.isNullOrBlank() || raw == "{}") return emptyMap()
    return runCatching {
        json.decodeFromString(sectionOpenCountsSerializer, raw)
            .entries
            .mapNotNull { (rawSite, inner) ->
                val cleanSite = rawSite.trim()
                if (cleanSite.isEmpty()) return@mapNotNull null
                val cleanedInner = inner.entries
                    .mapNotNull { (sec, cnt) ->
                        val cleanSec = sec.trim()
                        if (cleanSec.isNotEmpty() && cnt > 0) cleanSec to cnt else null
                    }
                    .toMap()
                if (cleanedInner.isNotEmpty()) SiteId.of(cleanSite) to cleanedInner else null
            }
            .toMap()
    }.getOrDefault(emptyMap())
}
