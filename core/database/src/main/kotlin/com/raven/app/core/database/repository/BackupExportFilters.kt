package com.raven.app.core.database.repository

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress

internal fun RavenBackupPayload.filterForExport(lockedPolicy: PrivateLibraryVisibility?): RavenBackupPayload {
    val visible = if (lockedPolicy == null) this else redactForLockedPrivateSpace(lockedPolicy)
    // Filter after redaction so an oversized private search still identifies its inbox entries.
    return visible.copy(savedSearches = visible.savedSearches.filter { it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH })
}

private fun RavenBackupPayload.redactForLockedPrivateSpace(
    policy: PrivateLibraryVisibility,
): RavenBackupPayload {
    fun allowsWork(siteId: SiteId, mediaId: String, seriesId: String? = null): Boolean =
        policy.allowsMedia(siteId, mediaId) && (seriesId.isNullOrBlank() || policy.allowsMedia(siteId, seriesId))

    fun allowsSmartShelf(shelf: SmartShelf): Boolean {
        val singleSite = shelf.siteIdFilter
        if (singleSite != null && !policy.allowsSite(singleSite)) return false
        return shelf.filterSpec.siteIds.none { raw -> !policy.allowsSite(SiteId.of(raw)) }
    }

    val redactedSettings = buildMap {
        for ((key, value) in settings) {
            when (key) {
                SettingsDataStore.KEY_HIDDEN_SITE_IDS -> Unit
                SettingsDataStore.KEY_ACTIVE_SITE_ID,
                SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID -> {
                    if (value.isBlank() || policy.allowsSite(SiteId.of(value))) put(key, value)
                }
                SettingsDataStore.KEY_PINNED_SITE_IDS,
                SettingsDataStore.KEY_CROSS_SEARCH_SITE_IDS,
                SettingsDataStore.KEY_INCOGNITO_SITE_IDS -> {
                    val visible = SettingsDataStore.decodeSiteIdList(value).filter { policy.allowsSite(it) }
                    if (key != SettingsDataStore.KEY_INCOGNITO_SITE_IDS || visible.isNotEmpty()) {
                        put(key, SettingsDataStore.encodeSiteIdList(visible))
                    }
                }
                else -> put(key, value)
            }
        }
    }
    val visibleShelves = shelves.filter { !it.isHidden && policy.allowsShelf(it.id) }
    val visibleShelfIds = visibleShelves.mapTo(hashSetOf()) { it.id }
    val visibleItems = shelfItems.filter { it.shelfId in visibleShelfIds && policy.allowsMedia(it.siteId, it.mediaId) }
    val hiddenSearchIds = savedSearches.filter { search ->
        search.siteIds.any { !policy.allowsSite(it) }
    }.mapTo(hashSetOf()) { it.id }
    return copy(
        watchProgress = watchProgress.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        readingProgress = readingProgress.filter { allowsWork(it.siteId, it.mediaId, it.seriesId) },
        favorites = favorites.filter { policy.allowsMedia(it.siteId, it.targetId) },
        shelves = BackupMerger.retainValidCovers(visibleShelves, visibleItems),
        shelfItems = visibleItems,
        smartShelves = smartShelves.filter(::allowsSmartShelf),
        pageBookmarks = pageBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        timeBookmarks = timeBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        imageFavorites = imageFavorites.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        tagSubscriptions = tagSubscriptions.filter { policy.allowsSite(it.siteId) },
        seriesFollows = seriesFollows.filter { policy.allowsMedia(it.siteId, it.seriesId) },
        savedSearches = savedSearches.filterNot { it.id in hiddenSearchIds }.map { search ->
            search.copy(
                filters = search.filters.copy(siteLanguages = search.filters.siteLanguages.filterKeys(policy::allowsSite)),
                baselinedSiteIds = search.baselinedSiteIds.filter(policy::allowsSite),
            )
        },
        updateInbox = updateInbox.filter { entry ->
            if (!policy.allowsMedia(entry.item.siteId, entry.item.id)) return@filter false
            val sourceSite = entry.sourceId.substringBefore(':', "").takeIf(String::isNotBlank)?.let(SiteId::of)
            when (entry.sourceKind) {
                InboxSourceKind.SAVED_SEARCH -> entry.sourceId !in hiddenSearchIds
                InboxSourceKind.TAG_SUBSCRIPTION -> sourceSite == null || policy.allowsSite(sourceSite)
                InboxSourceKind.SERIES_FOLLOW ->
                    sourceSite == null || policy.allowsMedia(sourceSite, entry.sourceId.substringAfter(':'))
            }
        },
        blockedTerms = blockedTerms.filter { term -> policy.allowsSite(term.siteId) },
        searchHistory = searchHistory.filter { policy.allowsSite(it.siteId) },
        playbackPreferences = playbackPreferences.filter { pref ->
            val site = pref.siteId
            site == null || policy.allowsSite(site)
        },
        readerPreferences = readerPreferences.filter { pref ->
            val site = pref.siteId
            val media = pref.mediaId
            site == null || (policy.allowsSite(site) && (media == null || policy.allowsMedia(site, media)))
        },
        siteLanguages = siteLanguages.filterKeys { policy.allowsSite(it) },
        novelAnnotations = novelAnnotations.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        readingSessions = readingSessions.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        settings = redactedSettings,
    )
}

/**
 * Removes device-local paths and applies wire limits on the export path.
 * [BackupDataRepository.applyBackup] keeps the real on-device URIs in its merge input.
 */
internal fun RavenBackupPayload.toPortableExport(): RavenBackupPayload = copy(
    // The backup format has a fixed query limit. Keep oversized queries intact on this device.
    searchHistory = searchHistory.filter { it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH },
    imageFavorites = imageFavorites.map { it.stripLocalDiskPath() },
    pageBookmarks = pageBookmarks.map { it.stripLocalCoverPath() },
    shelfItems = shelfItems.map { it.stripLocalCoverPath() },
    favorites = favorites.map { it.stripLocalCoverPath() },
    watchProgress = watchProgress.map { it.stripLocalCoverPath() },
    readingProgress = readingProgress.map { it.stripLocalCoverPath() },
    timeBookmarks = timeBookmarks.map { it.stripLocalCoverPath() },
    updateInbox = updateInbox.map { entry ->
        val item = entry.item
        if (item.siteId.hasLocalFileReference(item.coverUrl)) {
            entry.copy(item = item.copy(coverUrl = ""))
        } else {
            entry
        }
    },
    customTagTranslations = customTagTranslations.map {
        it.copy(
            namespace = it.namespace.take(RavenBackupPayload.MAX_TAG_NAMESPACE_LENGTH),
            rawSlug = it.rawSlug.take(RavenBackupPayload.MAX_TAG_SLUG_LENGTH),
            chineseName = it.chineseName.take(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH),
            intro = it.intro.take(RavenBackupPayload.MAX_TAG_INTRO_LENGTH),
        )
    },
)

private fun ImageFavorite.stripLocalDiskPath(): ImageFavorite {
    if (!siteId.hasLocalFileReference(imageUrl)) return this
    return copy(imageUrl = "")
}

private fun PageBookmark.stripLocalCoverPath(): PageBookmark {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

private fun ShelfItem.stripLocalCoverPath(): ShelfItem {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

private fun FavoriteItem.stripLocalCoverPath(): FavoriteItem {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

private fun WatchProgress.stripLocalCoverPath(): WatchProgress {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

private fun ReadingProgress.stripLocalCoverPath(): ReadingProgress {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

private fun TimeBookmark.stripLocalCoverPath(): TimeBookmark {
    if (!siteId.hasLocalFileReference(coverUrl)) return this
    return copy(coverUrl = "")
}

// Local comics imported from device files can carry `file://` thumbnails. Portable backups
// must not leak absolute storage paths, so every exported cover for a local source is scrubbed.
private fun SiteId.hasLocalFileReference(url: String): Boolean =
    isLocal && url.isNotBlank() && !UrlSanitizer.isHttpsUrl(url)
