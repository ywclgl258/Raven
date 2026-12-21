package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.model.SiteId
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** Filter before mapping rows to the domain model or counting them against the FTS limit. */
internal fun List<SmartShelfEntity>.visibleSmartShelves(hidden: Set<SiteId>): List<SmartShelfEntity> {
    if (isEmpty() || hidden.isEmpty()) return this
    return nativeVisibleSmartShelves(hidden) ?: filter { row ->
        val single = row.siteIdFilter
        if (!single.isNullOrBlank() && SiteId.of(single) in hidden) return@filter false
        if (row.filterJson.isBlank()) return@filter true
        try {
            val filter = RavenTypeConverters.json.decodeFromString(SiteFilter.serializer(), row.filterJson)
            filter.siteIds.orEmpty().none { it.isNotBlank() && SiteId.of(it) in hidden }
        } catch (_: SerializationException) {
            RavenLog.w("SmartShelf", "Hiding a shelf with an unreadable site filter while locked")
            false
        }
    }
}

@Serializable
private data class SiteFilter(val siteIds: List<String>? = null)

internal fun List<SmartShelfEntity>.nativeVisibleSmartShelves(hidden: Set<SiteId>): List<SmartShelfEntity>? =
    RustParsers.request(505, {
        int(hidden.size)
        hidden.forEach { text(it.value) }
        int(size)
        forEach { row ->
            text(row.siteIdFilter.orEmpty())
            text(row.filterJson)
        }
    }) {
        require(count(Int.SIZE_BYTES) == size)
        filter { flag() }
    }
