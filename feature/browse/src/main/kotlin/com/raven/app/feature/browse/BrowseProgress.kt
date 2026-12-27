package com.raven.app.feature.browse

import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun HistoryRepository.observeWatchMarkers(site: SiteId): Flow<Map<String, Float>> =
    observeWatchProgressBySite(site).distinctUntilChanged().map { rows ->
        rows.associate { it.mediaId to it.progressFraction }
    }

internal fun HistoryRepository.observeReadingMarkers(site: SiteId): Flow<Map<String, Float>> =
    observeReadingProgressBySite(site).distinctUntilChanged().map { rows ->
        buildMap {
            rows.forEach { put(it.mediaId, it.progressFraction) }
            rows.latestReadingByWork().forEach { put(it.workId, it.progressFraction) }
        }
    }
