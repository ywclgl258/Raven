package com.raven.app.core.security

import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale

/** Accumulates flattened per-site collections while decoding a legacy R34V backup. */
internal class LegacySiteBuckets {
    val watchProgress = mutableListOf<WatchProgress>()
    val readingProgress = mutableListOf<ReadingProgress>()
    val favorites = mutableListOf<FavoriteItem>()
    val tagSubscriptions = mutableListOf<TagSubscription>()
    val blockedTerms = mutableListOf<BlockedTerm>()
    val searchHistory = mutableListOf<SearchHistoryEntry>()
    val siteLanguages = LinkedHashMap<SiteId, ComicLanguage>()
    val settingsOut = LinkedHashMap<String, String>()
}

internal fun legacyItemSite(rawSite: String?, bucket: String): String =
    rawSite?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: bucket

internal fun mapLegacyFavorites(
    siteId: SiteId,
    rawSite: String,
    favorites: List<LegacyFavorite>,
    registry: SiteRegistry,
    out: LegacySiteBuckets,
) {
    for (fav in favorites) {
        val itemSite = legacyItemSite(fav.site, rawSite)
        if (itemSite != rawSite) {
            throw BackupValidationException("旧版收藏记录站点不匹配：$itemSite != $rawSite")
        }
        if (fav.target.isBlank()) {
            throw BackupValidationException("旧版收藏目标 ID 不能为空")
        }
        val kind = legacyFavoriteKind(fav.kind, siteId, registry)
        val resolvedUrl = legacyResolveUrl(siteId, fav.path, fav.target, registry)
        val extra = buildMap {
            if (fav.subtitle.isNotBlank()) put("subtitle", fav.subtitle)
            put("legacyKind", fav.kind)
        }
        out.favorites += FavoriteItem(
            siteId = siteId,
            targetId = fav.target,
            kind = kind,
            title = fav.title,
            url = resolvedUrl,
            coverUrl = fav.thumb,
            addedAt = fav.at,
            extra = extra,
        )
    }
}

internal fun mapLegacyWatches(
    siteId: SiteId,
    rawSite: String,
    watches: List<LegacyWatch>,
    registry: SiteRegistry,
    out: LegacySiteBuckets,
) {
    // R34V stores pos/dur in SECONDS; Raven stores positionMs/durationMs in MILLISECONDS.
    for (watch in watches) {
        val itemSite = legacyItemSite(watch.site, rawSite)
        if (itemSite != rawSite) {
            throw BackupValidationException("旧版观看记录站点不匹配：$itemSite != $rawSite")
        }
        if (watch.id.isBlank() || watch.position < 0L || watch.duration < 0L) {
            throw BackupValidationException("旧版观看记录字段无效")
        }
        val shortClip = watch.duration in 1L..40L
        val finished = watch.ended == true || when {
            watch.duration <= 0L || watch.position <= 0L -> false
            shortClip -> watch.ended == null && watch.position >= watch.duration
            else -> watch.position >= watch.duration - 20L
        }
        out.watchProgress += WatchProgress(
            siteId = siteId,
            mediaId = watch.id,
            url = legacyResolveUrl(siteId, watch.path, watch.id, registry),
            title = watch.title,
            coverUrl = watch.thumb,
            positionMs = watch.position * 1000L,
            durationMs = watch.duration * 1000L,
            updatedAt = watch.at,
            completed = finished,
            quality = watch.quality.takeIf { it.isNotBlank() },
        )
    }
}
