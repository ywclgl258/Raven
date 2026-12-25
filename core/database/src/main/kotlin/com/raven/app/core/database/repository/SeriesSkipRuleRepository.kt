package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.SeriesSkipRuleDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local offline intro/outro skip rules repository (`series_skip_rules`).
 */
class SeriesSkipRuleRepository(
    private val seriesSkipRuleDao: SeriesSkipRuleDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    fun observeRule(siteId: SiteId, seriesKey: String): Flow<SeriesSkipRule?> =
        transactionRunner.read(Select.SkipRule, siteId.value, seriesKey.trim(), native = { observeRule(it) }) {
            checkNotNull(seriesSkipRuleDao).observeOne(siteId.value, seriesKey.trim())
        }.map { it?.toDomain() }

    fun observeBySite(siteId: SiteId): Flow<List<SeriesSkipRule>> =
        transactionRunner.read(Select.SkipRulesBySite, siteId.value, native = { rules(it) }) {
            checkNotNull(seriesSkipRuleDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }

    fun observeAll(): Flow<List<SeriesSkipRule>> =
        transactionRunner.read(Select.SkipRules, native = { rules(it) }) {
            checkNotNull(seriesSkipRuleDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }

    suspend fun getRule(siteId: SiteId, seriesKey: String): SeriesSkipRule? {
        val key = seriesKey.trim()
        if (key.isEmpty()) return null
        return transactionRunner.read(Select.SkipRule, siteId.value, key, native = { rule(it) }) {
            checkNotNull(seriesSkipRuleDao).getOne(siteId.value, key)
        }?.toDomain()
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
        val row = prepared.toEntity()
        transactionRunner.write(
            Change.SaveRule, row.siteId, row.seriesKey, row.introStartMs, row.introEndMs, row.outroStartMs, row.autoSkip, row.updatedAt,
        ) ?: checkNotNull(seriesSkipRuleDao).upsert(row)
        return prepared
    }

    suspend fun deleteRule(siteId: SiteId, seriesKey: String) {
        val cleanKey = seriesKey.trim()
        if (cleanKey.isEmpty()) return
        transactionRunner.write(Change.DeleteRule, siteId.value, cleanKey) ?: checkNotNull(seriesSkipRuleDao).delete(siteId.value, cleanKey)
    }

    suspend fun clearBySite(siteId: SiteId) {
        transactionRunner.write(Change.DeleteSiteRules, siteId.value) ?: checkNotNull(seriesSkipRuleDao).deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        transactionRunner.write(Change.DeleteRules) ?: checkNotNull(seriesSkipRuleDao).deleteAll()
    }
}
