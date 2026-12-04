package com.raven.app.core.database.domain

import com.raven.app.core.common.ChineseScriptNormalizer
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
): List<PlaybackPreferences> = (local.asSequence() + incoming.asSequence())
    .map { it.sanitized() }
    .associateBy { it.siteId?.value ?: "*" }
    .values.toList()

internal fun mergeReaderPreferences(local: List<ReaderPreferences>, incoming: List<ReaderPreferences>): List<ReaderPreferences> =
    (local.asSequence() + incoming.asSequence())
        .map { it.sanitized() }
        .associateBy { "${it.siteId?.value ?: "*"}:${it.mediaId.orEmpty()}" }
        .values.toList()

private val legacyBlockedTermWhitespace = Regex("\\s+")

internal fun mergeBlockedTerms(local: List<BlockedTerm>, incoming: List<BlockedTerm>): List<BlockedTerm> {
    val byKey = linkedMapOf<String, BlockedTerm>()
    fun accept(entry: BlockedTerm) {
        val normalized = ChineseScriptNormalizer.toSimplified(entry.term.trim())
            .replace(legacyBlockedTermWhitespace, " ")
            .lowercase()
        if (normalized.isEmpty()) return
        val key = "${entry.siteId.value}:$normalized"
        val prev = byKey[key]
        byKey[key] = if (prev == null) entry.copy(term = normalized)
        else prev.copy(createdAt = minPositive(prev.createdAt, entry.createdAt))
    }
    local.forEach(::accept)
    incoming.forEach(::accept)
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
    val byKey = linkedMapOf<Pair<String, String>, TagTranslationEntry>()
    fun accept(entry: TagTranslationEntry, preferOnTie: Boolean) {
        val (embeddedNs, barePart) = TagDictionary.splitNamespace(entry.rawSlug)
        val slug = TagDictionary.normalizeBareSlug(barePart)
        val ns = TagDictionary.normalizeNamespace(entry.namespace).ifEmpty { embeddedNs }
        val zh = entry.chineseName.trim()
        if (slug.isEmpty() || zh.isEmpty()) return
        val normalized = entry.copy(
            namespace = ns,
            rawSlug = slug,
            chineseName = zh,
            intro = entry.intro.trim(),
            source = TagTranslationSource.USER_CUSTOM,
            updatedAt = entry.updatedAt.coerceAtLeast(0L),
        )
        val key = ns to slug
        val prev = byKey[key]
        if (prev == null || normalized.updatedAt.isNewerThan(prev.updatedAt, preferOnTie)) {
            byKey[key] = normalized
        }
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }
    val merged = byKey.values.sortedWith(
        compareByDescending<TagTranslationEntry> { it.updatedAt }
            .thenBy { it.namespace }
            .thenBy { it.rawSlug },
    )
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_CUSTOM_TAG_TRANSLATIONS) { "${it.namespace}:${it.rawSlug}" }
}
