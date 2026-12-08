package com.raven.app.core.security

import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.SiteRegistry

/** Mapped personal-library collections from a legacy R34V backup. */
internal data class LegacyPersonalMapped(
    val shelves: List<Shelf>,
    val shelfItems: List<ShelfItem>,
    val smartShelves: List<SmartShelf>,
    val pageBookmarks: List<PageBookmark>,
    val timeBookmarks: List<TimeBookmark>,
    val imageFavorites: List<ImageFavorite>,
    val savedSearches: List<SavedSearch>,
    val updateInbox: List<UpdateInboxItem>,
    val playbackPreferences: List<PlaybackPreferences>,
    val readerPreferences: List<ReaderPreferences>,
)

internal fun mapLegacyPersonal(
    personal: LegacyPersonalLibrary,
    legacyAt: Long,
    registry: SiteRegistry,
): LegacyPersonalMapped {
    val (shelves, shelfItems) = mapLegacyShelves(personal.shelves, registry)
    val smartShelves = mapLegacySmartShelves(personal.smartShelves, legacyAt)
    val pageBookmarks = personal.bookmarks.map { bookmark ->
        val v = bookmark.video
        val sid = legacyBucketSite(v.site)
        PageBookmark(
            id = "${sid.value}:${v.id}:${bookmark.page}",
            siteId = sid,
            mediaId = v.id,
            url = legacyResolveUrl(sid, v.url, v.id, registry),
            title = v.title,
            coverUrl = v.thumb,
            page = bookmark.page,
            scrollOffsetPx = bookmark.offset,
            createdAt = bookmark.at,
        )
    }
    val timeBookmarks = personal.timeBookmarks.map { bookmark ->
        val v = bookmark.video
        val sid = legacyBucketSite(v.site)
        TimeBookmark(
            id = bookmark.id,
            siteId = sid,
            mediaId = v.id,
            url = legacyResolveUrl(sid, v.url, v.id, registry),
            title = v.title,
            coverUrl = v.thumb,
            positionMs = bookmark.positionMs,
            label = bookmark.note,
            groupName = bookmark.group,
            createdAt = bookmark.at,
        )
    }
    val imageFavorites = personal.imageFavorites.map { fav ->
        val v = fav.video
        val sid = legacyBucketSite(v.site)
        ImageFavorite(
            id = "${sid.value}:${v.id}:${fav.page}",
            siteId = sid,
            mediaId = v.id,
            mediaTitle = v.title,
            pageUrl = if (sid.isLocal) fav.pageUrl else legacyResolveUrl(sid, fav.pageUrl, "", registry),
            imageUrl = fav.imageUrl,
            pageIndex = fav.page,
            addedAt = fav.at,
        )
    }
    val savedSearches = mapLegacySavedSearches(personal.savedSearches, legacyAt)
    val updateInbox = mapLegacyInbox(personal, savedSearches, registry)
    val playbackPreferences = personal.playbackPreferences.map { (siteKey, prefs) ->
        PlaybackPreferences(
            siteId = SiteId.of(siteKey),
            defaultSpeed = prefs.defaultRate,
            longPressSpeed = prefs.holdRate,
            seekStepSeconds = (prefs.seekStepMs / 1000L).toInt(),
            gestureSensitivitySeconds = (prefs.gestureRangeMs / 1000L).toInt(),
        )
    }
    val readerPreferences = mapLegacyReaderPreferences(personal)
    return LegacyPersonalMapped(
        shelves = shelves,
        shelfItems = shelfItems,
        smartShelves = smartShelves,
        pageBookmarks = pageBookmarks,
        timeBookmarks = timeBookmarks,
        imageFavorites = imageFavorites,
        savedSearches = savedSearches,
        updateInbox = updateInbox,
        playbackPreferences = playbackPreferences,
        readerPreferences = readerPreferences,
    )
}

private fun legacyBucketSite(rawSite: String?): SiteId =
    SiteId.of(rawSite?.takeIf { it.isNotBlank() } ?: "r34v")

private fun mapLegacySmartShelves(raw: List<LegacySmartShelf>, legacyAt: Long): List<SmartShelf> {
    val occurrences = mutableMapOf<String, Int>()
    return raw.map { shelf ->
        val rule = when (shelf.rule) {
            "UNFINISHED" -> SmartShelfRule.UNFINISHED
            "OFFLINE_UNSEEN" -> SmartShelfRule.OFFLINE_UNSEEN
            "RECENT" -> SmartShelfRule.RECENT
            else -> throw BackupValidationException("旧版智能片单规则无效：${shelf.rule}")
        }
        SmartShelf(
            id = shelf.id.ifBlank { legacyRecordId("shelf", shelf, occurrences) },
            name = shelf.name,
            rule = rule,
            mediaKindFilter = legacyCategoryOrNull(shelf.category),
            siteIdFilter = shelf.source.takeIf { it.isNotBlank() }?.let(SiteId::of),
            isPinned = false,
            createdAt = legacyAt,
        )
    }
}

private fun mapLegacySavedSearches(raw: List<LegacySavedSearch>, legacyAt: Long): List<SavedSearch> {
    val occurrences = mutableMapOf<String, Int>()
    return raw.map { search ->
        val resolvedId = search.id?.takeIf { it.isNotBlank() }
            ?: legacyRecordId("search", search.copy(id = null, languages = search.languages.toSortedMap()), occurrences)
        val sources = search.sources.map { SiteId.of(it) }
        val legacySiteLanguages = search.languages.map { (siteKey, value) ->
            val mapped = legacyComicLanguage(value)
                ?: throw BackupValidationException("保存搜索语言无效：$value")
            SiteId.of(siteKey) to mapped
        }.toMap()
        SavedSearch(
            id = resolvedId,
            name = search.name,
            query = search.query,
            scope = legacyScope(search.singleSiteScope),
            siteIds = sources,
            mediaKind = legacyCategoryOrNull(search.category),
            filters = legacyFilter(search.filter, search.includeTags, search.excludeTags)
                .copy(siteLanguages = legacySiteLanguages),
            createdAt = legacyAt,
        )
    }
}

private fun mapLegacyInbox(
    personal: LegacyPersonalLibrary,
    savedSearches: List<SavedSearch>,
    registry: SiteRegistry,
): List<UpdateInboxItem> {
    val updateInbox = mutableListOf<UpdateInboxItem>()
    for ((siteKey, inbox) in personal.inboxes) {
        val sid = SiteId.of(siteKey)
        inbox.entries.forEach { entry ->
            val media = legacyToMediaItem(entry.video, sid, registry)
            updateInbox += UpdateInboxItem(
                id = "sub:${sid.value}:${media.id}",
                sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                sourceId = sid.value,
                sourceLabel = sid.value,
                item = media,
                discoveredAt = entry.at,
                isRead = entry.read,
            )
        }
    }
    val savedSearchById = savedSearches.associateBy { it.id }
    for ((searchId, box) in personal.searchUpdates) {
        val label = savedSearchById[searchId]?.name ?: searchId
        box.entries.forEach { entry ->
            val sid = legacyBucketSite(entry.video.site)
            val media = legacyToMediaItem(entry.video, sid, registry)
            updateInbox += UpdateInboxItem(
                id = "search:$searchId:${media.compositeKey}",
                sourceKind = InboxSourceKind.SAVED_SEARCH,
                sourceId = searchId,
                sourceLabel = label,
                item = media,
                discoveredAt = entry.at,
                isRead = entry.read,
            )
        }
    }
    return updateInbox
}

internal fun legacyReadingProgress(
    siteId: SiteId,
    reading: LegacyReadingProgress,
    registry: SiteRegistry,
): ReadingProgress = ReadingProgress(
    siteId = siteId,
    mediaId = reading.entry.id,
    url = legacyResolveUrl(siteId, reading.entry.url, reading.entry.id, registry),
    title = reading.entry.title,
    coverUrl = reading.entry.thumb,
    kind = legacyMediaKind(siteId, reading.entry.mediaKind, registry),
    currentPage = reading.page,
    totalPages = reading.pages,
    scrollOffsetPx = reading.offset,
    updatedAt = reading.at,
    completed = reading.pages > 0 && reading.page >= reading.pages,
)
