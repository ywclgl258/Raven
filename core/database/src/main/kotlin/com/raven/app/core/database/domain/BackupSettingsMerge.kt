package com.raven.app.core.database.domain

import com.raven.app.core.common.ChineseScriptNormalizer
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.BackupMerger.MAX_BLOCKED_PER_SITE
import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TagTranslationSource

internal fun mergePortableSettings(local: Map<String, String>, incoming: Map<String, String>): Map<String, String> {
    val settings = (local + incoming).filterKeys { key ->
        key in SettingsDataStore.PORTABLE_BACKUP_KEYS ||
            key == "auto_download" ||
            key.startsWith("legacy_subscription_order_")
    }
    val key = SettingsDataStore.KEY_HIDDEN_SITE_IDS
    val hiddenSites = (SettingsDataStore.decodeSiteIdList(local[key]) + SettingsDataStore.decodeSiteIdList(incoming[key]))
        .distinct()
        .sortedBy { it.value }
    if (hiddenSites.isEmpty()) return settings
    return settings + (key to SettingsDataStore.encodeSiteIdList(hiddenSites))
}

internal fun mergePlaybackPreferences(
    local: List<PlaybackPreferences>,
    incoming: List<PlaybackPreferences>,
): List<PlaybackPreferences> =
    preferenceOverrides(local + incoming) { it.siteId?.value ?: "*" }.map { it.sanitized() }

internal fun mergeReaderPreferences(local: List<ReaderPreferences>, incoming: List<ReaderPreferences>): List<ReaderPreferences> =
    preferenceOverrides(local + incoming) {
        "${it.siteId?.value ?: "*"}:${it.mediaId?.takeIf(String::isNotBlank).orEmpty()}"
    }.map { it.sanitized() }

private fun <T> preferenceOverrides(rows: List<T>, key: (T) -> String): List<T> {
    if (rows.size < 2) return rows
    return RustParsers.request(407, {
        val keys = BackupKeys<String>()
        int(rows.size)
        rows.forEach { int(keys[key(it)]) }
    }) { indices(rows.size).map(rows::get) } ?: rows.associateBy(key).values.toList()
}

private val legacyBlockedTermWhitespace = Regex("\\s+")

internal fun mergeBlockedTerms(local: List<BlockedTerm>, incoming: List<BlockedTerm>): List<BlockedTerm> {
    val rows = (local.asSequence() + incoming.asSequence()).mapNotNull { entry ->
        val normalized = ChineseScriptNormalizer.toSimplified(entry.term.trim())
            .replace(legacyBlockedTermWhitespace, " ")
            .lowercase()
        if (normalized.isEmpty()) null else entry.copy(term = normalized)
    }.toList()
    if (rows.isEmpty()) return emptyList()
    RustParsers.request(69, {
        val keys = BackupKeys<String>()
        val sites = rows.map { it.siteId.value }.distinct().sorted().withIndex().associate { it.value to it.index }
        int(MAX_BLOCKED_PER_SITE)
        int(0)
        int(rows.size)
        rows.forEach { row ->
            int(keys["${row.siteId.value}:${row.term}"])
            int(sites.getValue(row.siteId.value))
            long(row.createdAt)
        }
    }) {
        buildList {
            while (hasRemaining()) add(source(rows).copy(createdAt = long()))
        }
    }?.let { return it }
    val byKey = linkedMapOf<String, BlockedTerm>()
    rows.forEach { entry ->
        val key = "${entry.siteId.value}:${entry.term}"
        val prev = byKey[key]
        byKey[key] = if (prev == null) entry
        else prev.copy(createdAt = minPositive(prev.createdAt, entry.createdAt))
    }
    return byKey.values
        .groupBy { it.siteId }
        .values
        .flatMap { siteList -> siteList.sortedByDescending { it.createdAt }.take(MAX_BLOCKED_PER_SITE) }
        .sortedWith(compareBy<BlockedTerm> { it.siteId.value }.thenByDescending { it.createdAt })
}

internal fun mergeCustomTagTranslations(
    local: List<TagTranslationEntry>,
    incoming: List<TagTranslationEntry>,
): List<TagTranslationEntry> {
    fun normalize(entry: TagTranslationEntry): TagTranslationEntry? {
        val (embeddedNs, barePart) = TagDictionary.splitNamespace(entry.rawSlug)
        val slug = TagDictionary.normalizeBareSlug(barePart)
        val ns = TagDictionary.normalizeNamespace(entry.namespace).ifEmpty { embeddedNs }
        val zh = entry.chineseName.trim()
        if (slug.isEmpty() || zh.isEmpty()) return null
        return entry.copy(
            namespace = ns,
            rawSlug = slug,
            chineseName = zh,
            intro = entry.intro.trim(),
            source = TagTranslationSource.USER_CUSTOM,
            updatedAt = entry.updatedAt.coerceAtLeast(0L),
        )
    }
    val first = local.mapNotNull(::normalize)
    val rows = first + incoming.mapNotNull(::normalize)
    if (rows.isEmpty()) return emptyList()
    val winners = RustParsers.request(403, {
        val keys = BackupKeys<Pair<String, String>>()
        int(rows.size)
        int(first.size)
        int(rows.size)
        rows.forEach { entry ->
            int(keys[entry.namespace to entry.rawSlug])
            long(entry.updatedAt)
        }
    }) { indices(rows.size).map(rows::get) } ?: run {
        val byKey = linkedMapOf<Pair<String, String>, TagTranslationEntry>()
        rows.forEachIndexed { index, entry ->
            val key = entry.namespace to entry.rawSlug
            val prev = byKey[key]
            if (prev == null || entry.updatedAt.isNewerThan(prev.updatedAt, index >= first.size)) {
                byKey[key] = entry
            }
        }
        byKey.values
    }
    val merged = winners.sortedWith(
        compareByDescending<TagTranslationEntry> { it.updatedAt }
            .thenBy { it.namespace }
            .thenBy { it.rawSlug },
    )
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_CUSTOM_TAG_TRANSLATIONS) { "${it.namespace}:${it.rawSlug}" }
}
