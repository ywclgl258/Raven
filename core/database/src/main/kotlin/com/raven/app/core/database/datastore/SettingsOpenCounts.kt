package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.datastore.SettingsKeys as Keys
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
    val raw = prefs[Keys.SITE_OPEN_COUNTS]
    nativeIncrementOpenCount(raw, siteId)?.let {
        prefs[Keys.SITE_OPEN_COUNTS] = it
        return
    }
    val current = decodeSiteOpenCounts(raw).toMutableMap()
    val prev = current[siteId] ?: 0
    current[siteId] = (prev + 1).coerceAtLeast(1)
    prefs[Keys.SITE_OPEN_COUNTS] = encodeSiteOpenCounts(current)
}

internal fun incrementSectionOpenIfAllowed(prefs: MutablePreferences, siteId: SiteId, sectionId: String) {
    if (isIncognito(prefs, siteId)) return
    val raw = prefs[Keys.SECTION_OPEN_COUNTS]
    nativeIncrementOpenCount(raw, siteId, sectionId)?.let {
        prefs[Keys.SECTION_OPEN_COUNTS] = it
        return
    }
    val outer = decodeSectionOpenCounts(raw)
        .mapValues { (_, inner) -> inner.toMutableMap() }
        .toMutableMap()
    val inner = outer.getOrPut(siteId) { LinkedHashMap() }
    val prev = inner[sectionId] ?: 0
    inner[sectionId] = (prev + 1).coerceAtLeast(1)
    prefs[Keys.SECTION_OPEN_COUNTS] = encodeSectionOpenCounts(outer)
}

private fun isIncognito(prefs: Preferences, siteId: SiteId): Boolean =
    prefs[Keys.INCOGNITO_MODE] == true || siteId.value in prefs[Keys.INCOGNITO_SITE_IDS].orEmpty()

// The DataStore edit owns the privacy check and atomic read/write. Only the two
// count maps are supplied to Rust, never the rest of the preferences snapshot.
internal fun nativeIncrementOpenCount(raw: String?, siteId: SiteId, sectionId: String? = null): String? =
    RustParsers.request(510, {
        int(if (sectionId == null) 1 else 2)
        text(raw.orEmpty())
        text(siteId.value)
        if (sectionId != null) text(sectionId)
    }) {
        text().also { require(it.startsWith('{') && it.endsWith('}')) }
    }

internal data class OpenCounts(
    val sites: Map<SiteId, Int>,
    val sections: Map<SiteId, Map<String, Int>>,
)

internal fun nativeOpenCounts(siteRaw: String?, sectionRaw: String?): OpenCounts? {
    if ((siteRaw.isNullOrEmpty() || siteRaw == "{}") && (sectionRaw.isNullOrEmpty() || sectionRaw == "{}")) {
        return OpenCounts(emptyMap(), emptyMap())
    }
    return RustParsers.request(510, {
        int(0)
        text(siteRaw.orEmpty())
        text(sectionRaw.orEmpty())
    }) {
        val sites = buildMap<SiteId, Int> {
            repeat(count(8)) {
                val site = SiteId(text())
                val value = int()
                require(value > 0 && put(site, value) == null)
            }
        }
        val sections = buildMap<SiteId, Map<String, Int>> {
            repeat(count(8)) {
                val site = SiteId(text())
                val counts = buildMap<String, Int> {
                    repeat(count(8)) {
                        val name = text()
                        val value = int()
                        require(name.isNotBlank() && value > 0 && put(name, value) == null)
                    }
                }
                require(counts.isNotEmpty() && put(site, counts) == null)
            }
        }
        OpenCounts(sites, sections)
    }
}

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
