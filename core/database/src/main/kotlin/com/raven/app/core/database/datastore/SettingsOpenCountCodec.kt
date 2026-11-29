package com.raven.app.core.database.datastore

import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.model.SiteId
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

private val json = RavenTypeConverters.json
private val siteOpenCountsSerializer = MapSerializer(String.serializer(), Int.serializer())
private val sectionOpenCountsSerializer = MapSerializer(
    String.serializer(),
    MapSerializer(String.serializer(), Int.serializer()),
)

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
