package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SettingsPortableBackup.LEGACY_ORDER_PREFIX
import com.raven.app.core.database.domain.BackupKeys
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId

internal fun RavenBackupPayload.filterForExport(lockedPolicy: PrivateLibraryVisibility?): RavenBackupPayload {
    if (lockedPolicy != null) return redactForLockedPrivateSpace(lockedPolicy)
    return copy(savedSearches = savedSearches.filter { it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH })
}

private fun RavenBackupPayload.redactForLockedPrivateSpace(
    policy: PrivateLibraryVisibility,
): RavenBackupPayload {
    val redactedSettings = buildMap {
        for ((key, value) in settings) {
            if (key.startsWith(LEGACY_ORDER_PREFIX)) {
                val site = key.removePrefix(LEGACY_ORDER_PREFIX)
                if (site.isNotBlank() && policy.allowsSite(SiteId.of(site))) put(key, value)
                continue
            }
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
    val selected = nativeLockedExportRows(policy) ?: kotlinLockedExportRows(policy)
    return copy(
        watchProgress = watchProgress.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        readingProgress = readingProgress.filter {
            policy.allowsMedia(it.siteId, it.mediaId) && policy.allowsMedia(it.siteId, it.workId)
        },
        favorites = favorites.filter { policy.allowsMedia(it.siteId, it.targetId) },
        shelves = selected.shelves,
        shelfItems = selected.shelfItems,
        smartShelves = selected.smartShelves,
        pageBookmarks = pageBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        timeBookmarks = timeBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        imageFavorites = imageFavorites.filter { policy.allowsMedia(it.siteId, it.mediaId) },
        tagSubscriptions = tagSubscriptions.filter { policy.allowsSite(it.siteId) },
        seriesFollows = seriesFollows.filter { policy.allowsMedia(it.siteId, it.seriesId) },
        savedSearches = selected.savedSearches.map { search ->
            search.copy(
                filters = search.filters.copy(siteLanguages = search.filters.siteLanguages.filterKeys(policy::allowsSite)),
                baselinedSiteIds = search.baselinedSiteIds.filter(policy::allowsSite),
            )
        },
        updateInbox = selected.updateInbox,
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

// Each group retains the original row order. Only per-export equality tokens,
// lengths and access decisions enter the native packet.
internal data class LockedExportRows(
    val shelves: List<Shelf>,
    val shelfItems: List<ShelfItem>,
    val smartShelves: List<SmartShelf>,
    val savedSearches: List<SavedSearch>,
    val updateInbox: List<UpdateInboxItem>,
)

private fun UpdateInboxItem.sourceSite(): SiteId? =
    sourceId.substringBefore(':', "").takeIf(String::isNotBlank)?.let(SiteId::of)

private fun UpdateInboxItem.allowsSeries(policy: PrivateLibraryVisibility): Boolean {
    val site = sourceSite() ?: return true
    return policy.allowsMedia(site, sourceId.substringAfter(':'))
}

private fun <T> RustParsers.Frame.selected(rows: List<T>): List<T> {
    require(count(Int.SIZE_BYTES) == rows.size)
    return rows.filter { flag() }
}

internal fun RavenBackupPayload.nativeLockedExportRows(policy: PrivateLibraryVisibility): LockedExportRows? {
    if (policy.revealPrivate || policy.restoring) return null
    if (shelves.isEmpty() && shelfItems.isEmpty() && smartShelves.isEmpty() &&
        savedSearches.isEmpty() && updateInbox.isEmpty()
    ) return null
    return RustParsers.request(508, {
        val sites = BackupKeys<SiteId>()
        val shelfIds = BackupKeys<String>()
        val searches = BackupKeys<String>()
        val covers = HashMap<String, Int>()
        int(BACKUP_SEARCH_QUERY_MAX_LENGTH)
        int(policy.hiddenSiteIds.size)
        policy.hiddenSiteIds.forEach { int(sites[it]) }

        int(shelves.size)
        shelves.forEach { row ->
            int(shelfIds[row.id])
            val cover = row.coverCompositeKey
            int(if (cover.isNullOrBlank()) -1 else covers.getOrPut(cover) { covers.size })
            flag(row.isHidden)
            flag(policy.allowsShelf(row.id))
        }
        int(shelfItems.size)
        shelfItems.forEach { row ->
            int(shelfIds[row.shelfId])
            int(if (covers.isEmpty()) -1 else covers[row.compositeKey] ?: -1)
            flag(policy.allowsMedia(row.siteId, row.mediaId))
        }
        int(smartShelves.size)
        smartShelves.forEach { row ->
            int(row.siteIdFilter?.let { sites[it] } ?: -1)
            int(row.filterSpec.siteIds.size)
            row.filterSpec.siteIds.forEach { int(sites[SiteId.of(it)]) }
        }
        int(savedSearches.size)
        savedSearches.forEach { row ->
            int(searches[row.id])
            int(row.query.length)
            int(row.siteIds.size)
            row.siteIds.forEach { int(sites[it]) }
        }
        int(updateInbox.size)
        updateInbox.forEach { entry ->
            flag(policy.allowsMedia(entry.item.siteId, entry.item.id))
            when (entry.sourceKind) {
                InboxSourceKind.SAVED_SEARCH -> {
                    int(0)
                    int(searches[entry.sourceId])
                }
                InboxSourceKind.TAG_SUBSCRIPTION -> {
                    int(1)
                    int(entry.sourceSite()?.let { sites[it] } ?: -1)
                }
                InboxSourceKind.SERIES_FOLLOW -> {
                    int(2)
                    flag(entry.allowsSeries(policy))
                }
            }
        }
    }) {
        require(count(Int.SIZE_BYTES) == shelves.size)
        val visibleShelves = shelves.mapNotNull { row ->
            when (int()) {
                0 -> null
                1 -> row
                2 -> row.copy(coverCompositeKey = null)
                else -> throw IllegalArgumentException("Invalid shelf action")
            }
        }
        LockedExportRows(visibleShelves, selected(shelfItems), selected(smartShelves), selected(savedSearches), selected(updateInbox))
    }
}

internal fun RavenBackupPayload.kotlinLockedExportRows(policy: PrivateLibraryVisibility): LockedExportRows {
    val visibleShelves = shelves.filter { !it.isHidden && policy.allowsShelf(it.id) }
    val visibleShelfIds = visibleShelves.mapTo(hashSetOf()) { it.id }
    val visibleItems = shelfItems.filter { it.shelfId in visibleShelfIds && policy.allowsMedia(it.siteId, it.mediaId) }
    val hiddenSearchIds = savedSearches.filter { search ->
        search.siteIds.any { !policy.allowsSite(it) }
    }.mapTo(hashSetOf()) { it.id }
    return LockedExportRows(
        shelves = BackupMerger.retainValidCovers(visibleShelves, visibleItems),
        shelfItems = visibleItems,
        smartShelves = smartShelves.filter { shelf ->
            shelf.siteIdFilter?.let(policy::allowsSite) != false &&
                shelf.filterSpec.siteIds.all { policy.allowsSite(SiteId.of(it)) }
        },
        savedSearches = savedSearches.filter { it.id !in hiddenSearchIds && it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH },
        updateInbox = updateInbox.filter { entry ->
            policy.allowsMedia(entry.item.siteId, entry.item.id) && when (entry.sourceKind) {
                InboxSourceKind.SAVED_SEARCH -> entry.sourceId !in hiddenSearchIds
                InboxSourceKind.TAG_SUBSCRIPTION -> entry.sourceSite()?.let(policy::allowsSite) != false
                InboxSourceKind.SERIES_FOLLOW -> entry.allowsSeries(policy)
            }
        },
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
