package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.SeriesSkipRuleDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local offline intro/outro skip rules repository (`series_skip_rules`).
 */
class SeriesSkipRuleRepository(
    private val seriesSkipRuleDao: SeriesSkipRuleDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observeRule(siteId: SiteId, seriesKey: String): Flow<SeriesSkipRule?> =
        seriesSkipRuleDao.observeOne(siteId.value, seriesKey.trim()).map { it?.toDomain() }

    fun observeBySite(siteId: SiteId): Flow<List<SeriesSkipRule>> =
        seriesSkipRuleDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeAll(): Flow<List<SeriesSkipRule>> =
        seriesSkipRuleDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun getRule(siteId: SiteId, seriesKey: String): SeriesSkipRule? {
        val key = seriesKey.trim()
        if (key.isEmpty()) return null
        return seriesSkipRuleDao.getOne(siteId.value, key)?.toDomain()
    }

    suspend fun saveRule(rule: SeriesSkipRule): SeriesSkipRule {
        val cleanKey = rule.seriesKey.trim()
        require(cleanKey.isNotEmpty()) { "SeriesSkipRule.seriesKey must not be blank" }
        val introStart = rule.introStartMs.coerceAtLeast(0L)
        val introEnd = rule.introEndMs.coerceAtLeast(0L)
        require(introEnd == 0L || introEnd > introStart) {
            "SeriesSkipRule.introEndMs must be 0 or greater than introStartMs"
        }
        val prepared = rule.copy(
            seriesKey = cleanKey,
            introStartMs = introStart,
            introEndMs = introEnd,
            outroStartMs = rule.outroStartMs.coerceAtLeast(0L),
            updatedAt = rule.updatedAt.takeIf { it > 0L } ?: clock(),
        )
        seriesSkipRuleDao.upsert(prepared.toEntity())
        return prepared
    }

    suspend fun deleteRule(siteId: SiteId, seriesKey: String) {
        val cleanKey = seriesKey.trim()
        if (cleanKey.isEmpty()) return
        seriesSkipRuleDao.delete(siteId.value, cleanKey)
    }

    suspend fun clearBySite(siteId: SiteId) {
        seriesSkipRuleDao.deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        seriesSkipRuleDao.deleteAll()
    }
}
