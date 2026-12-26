package com.raven.app.core.security

import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.sitespi.SiteRegistry
import java.io.InputStream
import java.util.Locale
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream

/**
 * Compatibility decoder for legacy R34V (`R34VBK01`) backups whose mapped JSON
 * exceeds the native preview frame. Maps the authenticated original into Raven's
 * [RavenBackupPayload], preserving `watch-later`, site-scoped collections, retired `kbj`/netflav,
 * and `r34local://<sha256>` local URIs.
 *
 * DTOs live in `LegacyR34vBackupModels`; value converters in `LegacyR34vBackupMapping`; shelves in
 * `LegacyR34vShelfMapper`; the rest of the personal library in `LegacyR34vPersonalMapper`; and the
 * per-site bucket mapping in `LegacyR34vSiteMapper`.
 */
internal object LegacyR34vBackupAdapter {

    private val legacyBooleanKeys = setOf(
        "translate_tags",
        "auto_fullscreen",
        "auto_download",
        "auto_update",
        "download_unmetered",
        "reduce_transparency",
        "stream_cache",
        "seek_cache",
    )

    private val legacyStringKeys = setOf(
        "quality",
        "native_speed",
        "cross_search_sites",
    )

    private val legacyKeyMapping = mapOf(
        "auto_update" to "auto_update_check",
        "download_unmetered" to "download_unmetered_only",
        "stream_cache" to "stream_cache_enabled",
        "seek_cache" to "seek_cache_enabled",
        "quality" to "preferred_quality",
        "native_speed" to "default_playback_speed",
        "cross_search_sites" to "cross_search_site_ids",
    )

    fun decodeToRavenPayload(rawJson: String, registry: SiteRegistry): RavenBackupPayload =
        rawJson.byteInputStream().use { decodeToRavenPayload(it, registry) }

    @OptIn(ExperimentalSerializationApi::class)
    fun decodeToRavenPayload(
        rawJson: InputStream,
        registry: SiteRegistry,
    ): RavenBackupPayload {
        val legacy = try {
            legacyJson.decodeFromStream(LegacyLibraryBackup.serializer(), rawJson)
        } catch (_: IllegalArgumentException) {
            // The serializer can include a fragment of the decrypted input in its exception.
            throw BackupValidationException("旧版 R34V 备份 JSON 解析失败")
        }

        if (legacy.schema != 1) {
            throw BackupValidationException("不支持的旧版 R34V 备份版本：${legacy.schema}")
        }

        val sites = mapSites(legacy.sites, legacy.at, registry)
        val settingsOut = LinkedHashMap<String, String>(sites.settingsOut)
        for ((key, value) in legacy.settings) {
            if (key !in legacyBooleanKeys && key !in legacyStringKeys) {
                throw BackupValidationException("旧版备份包含不允许的设置键：$key")
            }
            settingsOut[legacyKeyMapping[key] ?: key] = value
        }

        val personal = mapLegacyPersonal(legacy.personal, legacy.at, registry)
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = legacy.at,
            appVersion = "r34v-legacy",
            watchProgress = sites.watchProgress,
            readingProgress = sites.readingProgress,
            favorites = sites.favorites,
            tagSubscriptions = sites.tagSubscriptions,
            blockedTerms = sites.blockedTerms,
            searchHistory = sites.searchHistory,
            siteLanguages = sites.siteLanguages,
            settings = settingsOut,
            shelves = personal.shelves,
            shelfItems = personal.shelfItems,
            smartShelves = personal.smartShelves,
            pageBookmarks = personal.pageBookmarks,
            timeBookmarks = personal.timeBookmarks,
            imageFavorites = personal.imageFavorites,
            savedSearches = personal.savedSearches,
            updateInbox = personal.updateInbox,
            playbackPreferences = personal.playbackPreferences,
            readerPreferences = personal.readerPreferences,
        )
    }

    private fun mapSites(
        siteBackups: List<LegacySiteBackup>,
        legacyAt: Long,
        registry: SiteRegistry,
    ): LegacySiteBuckets {
        val out = LegacySiteBuckets()
        // Reject duplicate site buckets or cross-site contamination before flattening.
        val seenSiteBuckets = HashSet<String>()
        for (bucket in siteBackups) {
            val rawSite = bucket.site.trim().lowercase(Locale.ROOT)
            if (rawSite.isEmpty() || !seenSiteBuckets.add(rawSite)) {
                throw BackupValidationException("旧版备份包含重复或空的站点段：'${bucket.site}'")
            }
            val siteId = SiteId.of(rawSite)
            mapLegacyFavorites(siteId, rawSite, bucket.favorites, registry, out)
            mapLegacyWatches(siteId, rawSite, bucket.watches, registry, out)
            bucket.readings.forEach { reading ->
                val entrySite = legacyItemSite(reading.entry.site, rawSite)
                if (entrySite != rawSite) {
                    throw BackupValidationException("旧版阅读记录站点不匹配：$entrySite != $rawSite")
                }
                out.readingProgress += legacyReadingProgress(siteId, reading, registry)
            }
            bucket.subscriptions.forEachIndexed { index, sub ->
                val subSite = legacyItemSite(sub.site, rawSite)
                if (subSite != rawSite) {
                    throw BackupValidationException("旧版订阅记录站点不匹配：$subSite != $rawSite")
                }
                out.tagSubscriptions += TagSubscription(
                    siteId = siteId,
                    slug = sub.slug,
                    label = sub.label.ifBlank { sub.slug },
                    url = legacyResolveUrl(siteId, sub.url, "", registry),
                    scope = SearchScope.TAG,
                    sortOrder = index,
                    createdAt = sub.at,
                )
            }
            bucket.blocked.forEach { term -> out.blockedTerms += BlockedTerm(siteId = siteId, term = term) }
            bucket.searches.forEachIndexed { idx, query ->
                out.searchHistory += SearchHistoryEntry(
                    siteId = siteId,
                    query = query,
                    scope = SearchScope.ALL,
                    searchedAt = (legacyAt - idx).coerceAtLeast(0L),
                )
            }
            mapLanguage(siteId, bucket.language, out)
            mapSubscriptionOrder(siteId, bucket.order, out)
        }
        return out
    }

    private fun mapLanguage(siteId: SiteId, raw: String, out: LegacySiteBuckets) {
        val lang = legacyComicLanguage(raw)
            ?: throw BackupValidationException("旧版语言设置无效：$raw")
        if (lang != ComicLanguage.ALL) {
            out.siteLanguages[siteId] = lang
        }
    }

    private fun mapSubscriptionOrder(siteId: SiteId, order: String, out: LegacySiteBuckets) {
        // Preserve non-default subscription order losslessly.
        if (order !in setOf("SUBSCRIBED", "INTERLEAVED", "TITLE")) {
            throw BackupValidationException("旧版订阅排序无效：$order")
        }
        if (order != "SUBSCRIBED") {
            out.settingsOut["legacy_subscription_order_${siteId.value}"] = order
        }
    }
}
