package com.raven.app.core.database.repository

import com.raven.app.core.common.ChineseScriptNormalizer
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.TagTranslationDao
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.TagDictionaryStats
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TagTranslationSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Persists community EhTagTranslation entries and user custom tag overrides in Room
 * (`tag_translations`) and hydrates [TagDictionary] dynamic layers atomically.
 */
class TagDictionaryRepository(
    private val tagTranslationDao: TagTranslationDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val runtimeDictionary: TagDictionary = TagDictionary.default,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _revision = MutableStateFlow(0L)
    private val hydrateMutex = Mutex()

    /** Monotonic counter incremented every time [hydrateRuntimeDictionary] refreshes [runtimeDictionary]. */
    fun observeRevision(): StateFlow<Long> = _revision.asStateFlow()

    private fun countFor(source: TagTranslationSource) =
        transactionRunner.read(Select.TranslationCount, source.name, native = { translationCount(it) }) {
            tagTranslationDao.observeCountBySource(source)
        }

    private suspend fun translationsFor(source: TagTranslationSource) =
        transactionRunner.read(Select.Translations, source.name, native = { loadTagTranslation(it) }) {
            tagTranslationDao.getBySource(source)
        }

    private suspend fun clearSource(source: TagTranslationSource) {
        transactionRunner.write(Change.RemoveTranslations, source.name) ?: tagTranslationDao.deleteBySource(source)
    }

    fun observeStats(): Flow<TagDictionaryStats> = combine(
        countFor(TagTranslationSource.COMMUNITY_EHTAG),
        countFor(TagTranslationSource.USER_CUSTOM),
    ) { communityCount, customCount ->
        TagDictionaryStats(
            builtInCount = runtimeDictionary.builtInSize,
            communityCount = communityCount,
            customCount = customCount,
        )
    }

    fun observeCustomEntries(): Flow<List<TagTranslationEntry>> =
        transactionRunner.read(Select.Translations, TagTranslationSource.USER_CUSTOM.name, native = { translations(it) }) {
            tagTranslationDao.observeBySource(TagTranslationSource.USER_CUSTOM)
        }.map { rows -> rows.map { it.toDomain() } }

    suspend fun getCustomEntries(): List<TagTranslationEntry> =
        translationsFor(TagTranslationSource.USER_CUSTOM).map { it.toDomain() }

    suspend fun searchEntries(query: String, limit: Int = 50): List<TagTranslationEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        val escaped = escapeLikeQuery(trimmed)
        return transactionRunner.read(Select.FindTranslations, escaped, escaped, limit, native = { loadTagTranslation(it) }) {
            tagTranslationDao.search(escaped, limit)
        }.map { it.toDomain() }
    }

    /**
     * Adds or updates a `USER_CUSTOM` translation override and immediately refreshes
     * [runtimeDictionary] custom layer without reloading 40,000+ community entries.
     */
    suspend fun upsertCustomEntry(
        rawSlug: String,
        chineseName: String,
        namespace: String = "",
        intro: String = "",
    ): Boolean {
        val (embeddedNs, barePart) = TagDictionary.splitNamespace(rawSlug)
        val normalizedSlug = TagDictionary.normalizeBareSlug(barePart)
        val normalizedNs = TagDictionary.normalizeNamespace(namespace).ifEmpty { embeddedNs }
        val trimmedZh = chineseName.trim()
        if (normalizedSlug.isEmpty() || trimmedZh.isEmpty()) return false

        val row = TagTranslationEntity(
            // Clamped to the backup-export bounds: the editor must not be able to persist a
            // translation that would later make the whole backup fail validation.
            namespace = normalizedNs.take(RavenBackupPayload.MAX_TAG_NAMESPACE_LENGTH),
            rawSlug = normalizedSlug.take(RavenBackupPayload.MAX_TAG_SLUG_LENGTH),
            source = TagTranslationSource.USER_CUSTOM,
            chineseName = trimmedZh.take(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH),
            intro = intro.trim().take(RavenBackupPayload.MAX_TAG_INTRO_LENGTH),
            updatedAt = clock(),
        )
        transactionRunner.write(Change.SaveTranslation, *row.arguments()) ?: tagTranslationDao.upsert(row)
        hydrateCustomLayer()
        return true
    }

    suspend fun upsertCustomTranslation(
        rawSlug: String,
        chineseName: String,
        namespace: String = "",
        intro: String = "",
    ): Boolean = upsertCustomEntry(rawSlug, chineseName, namespace, intro)

    suspend fun deleteCustomEntry(rawSlug: String, namespace: String = "") {
        val (embeddedNs, barePart) = TagDictionary.splitNamespace(rawSlug)
        val normalizedSlug = TagDictionary.normalizeBareSlug(barePart)
        val normalizedNs = TagDictionary.normalizeNamespace(namespace).ifEmpty { embeddedNs }
        if (normalizedSlug.isEmpty()) return
        val source = TagTranslationSource.USER_CUSTOM
        transactionRunner.write(Change.DeleteTranslation, source.name, normalizedNs, normalizedSlug)
            ?: tagTranslationDao.delete(source, normalizedNs, normalizedSlug)
        hydrateCustomLayer()
    }

    suspend fun deleteCustomTranslation(rawSlug: String, namespace: String = "") =
        deleteCustomEntry(rawSlug, namespace)

    suspend fun clearCustomEntries() {
        clearSource(TagTranslationSource.USER_CUSTOM)
        hydrateCustomLayer()
    }

    /**
     * Transactionally replaces all `COMMUNITY_EHTAG` entries (safe for 40,000+ rows via
     * SQLite-friendly chunked upserts) and immediately rehydrates [runtimeDictionary].
     */
    suspend fun replaceCommunityEntries(entries: List<TagTranslationEntry>): Int {
        val normalizedList = prepareCommunityEntries(entries, clock())
        // Community packs carry 40,000+ rows; suspend per-row FTS triggers during bulk replace
        // so `DELETE FROM library_search_fts WHERE sync_key = ...` does not degenerate to O(N^2)
        // and starve the single SQLite write connection.
        transactionRunner.runWithoutFtsTriggers {
            clearSource(TagTranslationSource.COMMUNITY_EHTAG)
            // Keep bind parameters <= 900 per statement for API 24 SQLite compatibility (6 cols * 150 = 900).
            normalizedList.asSequence().chunked(UPSERT_CHUNK_SIZE).forEach { chunk ->
                transactionRunner.nativeRoom?.writeBatch(
                    Change.ImportTranslations,
                    chunk.map { it.arguments() },
                ) ?: tagTranslationDao.upsertAll(chunk)
            }
        }
        hydrateCommunityLayer()
        return normalizedList.size
    }

    suspend fun replaceCommunityTranslations(entries: List<TagTranslationEntry>): Int =
        replaceCommunityEntries(entries)

    suspend fun clearCommunityEntries() {
        transactionRunner.runWithoutFtsTriggers {
            clearSource(TagTranslationSource.COMMUNITY_EHTAG)
        }
        hydrateCommunityLayer()
    }

    suspend fun hydrateCustomLayer(): Int = hydrateMutex.withLock {
        val customRows = translationsFor(TagTranslationSource.USER_CUSTOM)
        val (customBare, customNamespaced) = partitionRows(customRows)
        runtimeDictionary.updateCustomLayer(
            customBare = customBare,
            customNamespaced = customNamespaced,
        )
        _revision.update { it + 1L }
        customRows.size
    }

    suspend fun hydrateCommunityLayer(): Int = hydrateMutex.withLock {
        val communityRows = translationsFor(TagTranslationSource.COMMUNITY_EHTAG)
        val (communityBare, communityNamespaced) = partitionRows(communityRows)
        runtimeDictionary.updateCommunityLayer(
            communityBare = communityBare,
            communityNamespaced = communityNamespaced,
        )
        _revision.update { it + 1L }
        communityRows.size
    }

    /**
     * Loads persisted `COMMUNITY_EHTAG` and `USER_CUSTOM` rows from Room and pushes them
     * atomically into [runtimeDictionary] via [TagDictionary.updateDynamicLayers].
     */
    suspend fun hydrateRuntimeDictionary(): TagDictionaryStats = hydrateMutex.withLock {
        val communityRows = translationsFor(TagTranslationSource.COMMUNITY_EHTAG)
        val customRows = translationsFor(TagTranslationSource.USER_CUSTOM)

        val (communityBare, communityNamespaced) = partitionRows(communityRows)
        val (customBare, customNamespaced) = partitionRows(customRows)

        runtimeDictionary.updateDynamicLayers(
            communityBare = communityBare,
            communityNamespaced = communityNamespaced,
            customBare = customBare,
            customNamespaced = customNamespaced,
        )
        _revision.update { it + 1L }

        TagDictionaryStats(
            builtInCount = runtimeDictionary.builtInSize,
            communityCount = communityRows.size,
            customCount = customRows.size,
        )
    }

    private fun partitionRows(rows: List<TagTranslationEntity>): Pair<Map<String, String>, Map<String, String>> {
        val bare = LinkedHashMap<String, String>()
        val namespaced = LinkedHashMap<String, String>()
        for (row in rows) {
            if (row.namespace.isBlank()) {
                bare[row.rawSlug] = row.chineseName
            } else {
                namespaced["${row.namespace}:${row.rawSlug}"] = row.chineseName
            }
        }
        return bare to namespaced
    }

    private fun escapeLikeQuery(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    companion object {
        private const val UPSERT_CHUNK_SIZE: Int = 150
    }
}

/** Resolve duplicate keys across JNI batches before entering the single Room transaction. */
internal fun prepareCommunityEntries(entries: List<TagTranslationEntry>, now: Long): Collection<TagTranslationEntity> {
    val unique = LinkedHashMap<Pair<String, String>, TagTranslationEntity>(entries.size)
    entries.asSequence().chunked(1024).forEach { batch ->
        val rows = RustParsers.request(70, {
            long(now)
            int(batch.size)
            batch.forEach { entry ->
                long(entry.updatedAt)
                flag(entry.chineseName.isNotBlank())
                text(entry.namespace)
                text(entry.rawSlug)
                val simplified = ChineseScriptNormalizer.toSimplified(entry.rawSlug)
                text(if (simplified === entry.rawSlug) "" else simplified)
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    val index = int().also { require(it in batch.indices) }
                    val namespace = text()
                    val slug = text()
                    val updatedAt = long()
                    require(slug.isNotEmpty() && batch[index].chineseName.isNotBlank())
                    add(batch[index].communityRow(namespace, slug, updatedAt))
                }
            }
        } ?: batch.mapNotNull { entry ->
            val (embedded, bare) = TagDictionary.splitNamespace(entry.rawSlug)
            val slug = TagDictionary.normalizeBareSlug(bare)
            if (slug.isEmpty() || entry.chineseName.isBlank()) return@mapNotNull null
            val namespace = TagDictionary.normalizeNamespace(entry.namespace).ifEmpty { embedded }
            entry.communityRow(namespace, slug, entry.updatedAt.takeIf { it > 0L } ?: now)
        }
        rows.forEach { row -> unique[row.namespace to row.rawSlug] = row }
    }
    return unique.values
}

private fun TagTranslationEntry.communityRow(namespace: String, slug: String, timestamp: Long) =
    TagTranslationEntity(
        namespace = namespace,
        rawSlug = slug,
        source = TagTranslationSource.COMMUNITY_EHTAG,
        chineseName = chineseName.trim(),
        intro = intro.trim(),
        updatedAt = timestamp,
    )
