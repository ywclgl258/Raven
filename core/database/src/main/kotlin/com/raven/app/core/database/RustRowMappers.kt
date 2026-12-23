package com.raven.app.core.database

import com.raven.app.core.database.converter.RavenMediaTypeConverters
import com.raven.app.core.database.converter.RavenReadingTypeConverters
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.DownloadCatalogRow
import com.raven.app.core.database.dao.DownloadOrganizationRow
import com.raven.app.core.database.dao.LibrarySearchCandidate
import com.raven.app.core.database.dao.LibrarySearchRow
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.database.entity.WatchProgressEntity

private val typeConv = RavenTypeConverters()
private val mediaConv = RavenMediaTypeConverters()
private val readingConv = RavenReadingTypeConverters()

/** Converts Room-style bind arguments to the parameter types accepted by [NativeSqliteConnection.query]. */
internal fun normalizeSqlArgs(args: Array<out Any?>): List<Any?> =
    args.map { value ->
        when (value) {
            null -> null
            is Boolean -> if (value) 1L else 0L
            is Byte -> value.toLong()
            is Short -> value.toLong()
            is Int -> value.toLong()
            is Long -> value
            is Float -> value.toDouble()
            is Double -> value
            is String -> value
            is ByteArray -> value
            is Enum<*> -> value.name
            else -> error("unsupported SQL query argument type ${value::class.simpleName}")
        }
    }

private fun List<Any?>.str(i: Int): String = this[i] as String
private fun List<Any?>.strOrNull(i: Int): String? = this[i] as String?
private fun List<Any?>.lng(i: Int): Long = (this[i] as Number).toLong()
private fun List<Any?>.lngOrNull(i: Int): Long? = (this[i] as Number?)?.toLong()
private fun List<Any?>.intVal(i: Int): Int = (this[i] as Number).toInt()
private fun List<Any?>.intOrNull(i: Int): Int? = (this[i] as Number?)?.toInt()
private fun List<Any?>.flt(i: Int): Float = (this[i] as Number).toFloat()
private fun List<Any?>.bool(i: Int): Boolean = (this[i] as Number).toLong() != 0L
private fun List<Any?>.boolOrNull(i: Int): Boolean? = (this[i] as Number?)?.let { it.toLong() != 0L }

// Column order verified against core/database/schemas/.../20.json.

internal fun List<Any?>.toWatchProgress(): WatchProgressEntity = WatchProgressEntity(
    siteId = str(0),
    mediaId = str(1),
    url = str(2),
    title = str(3),
    coverUrl = str(4),
    positionMs = lng(5),
    durationMs = lng(6),
    updatedAt = lng(7),
    completed = bool(8),
    quality = strOrNull(9),
)

internal fun List<Any?>.toReadingProgress(): ReadingProgressEntity = ReadingProgressEntity(
    siteId = str(0),
    mediaId = str(1),
    url = str(2),
    title = str(3),
    coverUrl = str(4),
    kind = mediaConv.toMediaKind(str(5)),
    currentPage = intVal(6),
    totalPages = intVal(7),
    scrollOffsetPx = intVal(8),
    updatedAt = lng(9),
    completed = bool(10),
    seriesId = strOrNull(11),
    seriesTitle = strOrNull(12),
    seriesUrl = strOrNull(13),
)

internal fun List<Any?>.toFavorite(): FavoriteEntity = FavoriteEntity(
    siteId = str(0),
    kind = mediaConv.toFavoriteKind(str(1)),
    targetId = str(2),
    title = str(3),
    url = str(4),
    coverUrl = str(5),
    addedAt = lng(6),
    extra = typeConv.toStringMap(str(7)),
)

internal fun List<Any?>.toShelf(): ShelfEntity = ShelfEntity(
    id = str(0),
    name = str(1),
    note = str(2),
    isPinned = bool(3),
    isSystem = bool(4),
    coverCompositeKey = strOrNull(5),
    createdAt = lng(6),
    modifiedAt = lng(7),
    isHidden = bool(8),
)

internal fun List<Any?>.toShelfItem(): ShelfItemEntity = ShelfItemEntity(
    shelfId = str(0),
    siteId = str(1),
    mediaId = str(2),
    url = str(3),
    kind = mediaConv.toMediaKind(str(4)),
    title = str(5),
    coverUrl = str(6),
    position = intVal(7),
    addedAt = lng(8),
    completed = bool(9),
    durationSeconds = intOrNull(10),
    pageCount = intOrNull(11),
    completionChangedAt = lngOrNull(12),
)

internal fun List<Any?>.toSmartShelf(): SmartShelfEntity = SmartShelfEntity(
    id = str(0),
    name = str(1),
    rule = readingConv.toSmartShelfRule(str(2)),
    mediaKindFilter = strOrNull(3)?.let(mediaConv::toMediaKind),
    siteIdFilter = strOrNull(4),
    isPinned = bool(5),
    createdAt = lng(6),
    filterJson = str(7),
)

internal fun List<Any?>.toPageBookmark(): PageBookmarkEntity = PageBookmarkEntity(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
    url = str(3),
    title = str(4),
    coverUrl = str(5),
    page = intVal(6),
    totalPages = intVal(7),
    scrollOffsetPx = intVal(8),
    note = str(9),
    createdAt = lng(10),
)

internal fun List<Any?>.toTimeBookmark(): TimeBookmarkEntity = TimeBookmarkEntity(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
    url = str(3),
    title = str(4),
    coverUrl = str(5),
    positionMs = lng(6),
    durationMs = lng(7),
    label = str(8),
    groupName = str(9),
    createdAt = lng(10),
    endPositionMs = lngOrNull(11),
)

internal fun List<Any?>.toImageFavorite(): ImageFavoriteEntity = ImageFavoriteEntity(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
    mediaTitle = str(3),
    pageUrl = str(4),
    imageUrl = str(5),
    pageIndex = intVal(6),
    addedAt = lng(7),
)

internal fun List<Any?>.toTagSubscription(): TagSubscriptionEntity = TagSubscriptionEntity(
    siteId = str(0),
    slug = str(1),
    label = str(2),
    url = str(3),
    scope = readingConv.toSearchScope(str(4)),
    sortOrder = intVal(5),
    createdAt = lng(6),
    lastCheckedAt = lngOrNull(7),
    avgUpdateIntervalMs = lngOrNull(8),
    nextCheckAfterMs = lngOrNull(9),
)

internal fun List<Any?>.toSavedSearch(): SavedSearchEntity = SavedSearchEntity(
    id = str(0),
    name = str(1),
    query = str(2),
    scope = readingConv.toSearchScope(str(3)),
    siteIds = typeConv.toStringList(str(4)),
    mediaKind = strOrNull(5)?.let(mediaConv::toMediaKind),
    sort = readingConv.toFeedSort(str(6)),
    language = readingConv.toComicLanguage(str(7)),
    filters = typeConv.toAdvancedSearchFilters(str(8)),
    createdAt = lng(9),
    lastCheckedAt = lngOrNull(10),
    baselinedSiteIds = typeConv.toStringList(str(11)),
)

internal fun List<Any?>.toUpdateInbox(): UpdateInboxEntity = UpdateInboxEntity(
    id = str(0),
    sourceKind = mediaConv.toInboxSourceKind(str(1)),
    sourceId = str(2),
    sourceLabel = str(3),
    siteId = str(4),
    mediaId = str(5),
    item = typeConv.toMediaItem(str(6)),
    discoveredAt = lng(7),
    isRead = bool(8),
)

internal fun List<Any?>.toBlockedTerm(): BlockedTermEntity = BlockedTermEntity(
    siteId = str(0),
    term = str(1),
    createdAt = lng(2),
)

internal fun List<Any?>.toSearchHistory(): SearchHistoryEntity = SearchHistoryEntity(
    siteId = str(0),
    query = str(1),
    scope = readingConv.toSearchScope(str(2)),
    searchedAt = lng(3),
)

internal fun List<Any?>.toDownloadItem(): DownloadItemEntity = DownloadItemEntity(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
    url = str(3),
    title = str(4),
    coverUrl = str(5),
    kind = mediaConv.toDownloadKind(str(6)),
    status = mediaConv.toDownloadStatus(str(7)),
    quality = strOrNull(8),
    groupName = str(9),
    progressFraction = flt(10),
    completedUnits = intVal(11),
    totalUnits = intVal(12),
    downloadedBytes = lng(13),
    totalBytes = lngOrNull(14),
    selectedPages = typeConv.toIntList(str(15)),
    errorCategory = strOrNull(16)?.let(mediaConv::toDownloadErrorCategory),
    errorMessage = strOrNull(17),
    retryAtEpochMs = lngOrNull(18),
    priority = intVal(19),
    storageLocation = mediaConv.toStorageLocation(str(20)),
    localPath = strOrNull(21),
    createdAt = lng(22),
    updatedAt = lng(23),
    pinnedKeep = bool(24),
    isSiteDownload = boolOrNull(25),
    tagsJson = str(26),
)

internal fun List<Any?>.toPlaybackPreferences(): PlaybackPreferencesEntity = PlaybackPreferencesEntity(
    siteId = str(0),
    defaultSpeed = flt(1),
    longPressSpeed = flt(2),
    seekStepSeconds = intVal(3),
    gestureSensitivitySeconds = intVal(4),
    preferredQuality = str(5),
    autoFullscreen = bool(6),
    autoDownload = bool(7),
    subtitleOffsetMs = intVal(8),
)

internal fun List<Any?>.toReaderPreferences(): ReaderPreferencesEntity = ReaderPreferencesEntity(
    siteId = str(0),
    mediaId = str(1),
    mode = readingConv.toReaderMode(str(2)),
    fit = readingConv.toReaderFit(str(3)),
    startPosition = readingConv.toReaderStartPosition(str(4)),
    cropPercent = intVal(5),
    combineCover = bool(6),
    preferOriginalImages = bool(7),
    volumeKeyPaging = bool(8),
    reverseVolumeKeys = bool(9),
    keepScreenOn = bool(10),
    brightnessPercent = intVal(11),
    colorFilter = str(12),
    colorFilterIntensity = intVal(13),
    autoTrimMargins = bool(14),
    autoScrollSpeedDp = intVal(15),
    spreadPageOffset = intVal(16),
    spreadSoloWidePages = bool(17),
    spreadPageShift = intVal(18),
    tapZonePreset = str(19),
    stripPageGapDp = intVal(20),
    smartEdgeBackground = bool(21),
    autoWebtoonDetect = bool(22),
    backgroundPalette = str(23),
    pageAnimation = str(24),
    tapZoneActions = strOrNull(25),
)

internal fun List<Any?>.toBrowsePosition(): BrowsePositionEntity = BrowsePositionEntity(
    positionKey = str(0),
    siteId = str(1),
    workId = str(2),
    throughPage = intVal(3),
    shelfId = str(4),
    updatedAt = lng(5),
)

internal fun List<Any?>.toTagTranslation(): TagTranslationEntity = TagTranslationEntity(
    namespace = str(0),
    rawSlug = str(1),
    source = readingConv.toTagTranslationSource(str(2)),
    chineseName = str(3),
    intro = str(4),
    updatedAt = lng(5),
)

internal fun List<Any?>.toMediaTagCache(): MediaTagCacheEntity = MediaTagCacheEntity(
    siteId = str(0),
    mediaId = str(1),
    tagsJson = str(2),
    authorsJson = str(3),
    updatedAt = lng(4),
)

internal fun List<Any?>.toMediaLike(): MediaLikeEntity = MediaLikeEntity(
    siteId = str(0),
    mediaId = str(1),
    kind = mediaConv.toMediaKind(str(2)),
    title = str(3),
    url = str(4),
    coverUrl = str(5),
    authorName = str(6),
    tagsJson = str(7),
    likedAt = lng(8),
)

internal fun List<Any?>.toBackupRestoreJournal(): BackupRestoreJournalEntity = BackupRestoreJournalEntity(
    id = intVal(0),
    restoreId = str(1),
    createdAt = lng(2),
    settingsJson = str(3),
    siteLanguagesJson = str(4),
)

internal fun List<Any?>.toSeriesFollow(): SeriesFollowEntity = SeriesFollowEntity(
    siteId = str(0),
    seriesId = str(1),
    title = str(2),
    url = str(3),
    coverUrl = str(4),
    createdAt = lng(5),
    lastCheckedAt = lngOrNull(6),
    seenChapterIds = typeConv.toStringList(str(7)),
    autoDownload = bool(8),
    avgUpdateIntervalMs = lngOrNull(9),
    nextCheckAfterMs = lngOrNull(10),
)

internal fun List<Any?>.toLocalMediaMetadata(): LocalMediaMetadataEntity = LocalMediaMetadataEntity(
    localId = str(0),
    title = strOrNull(1),
    author = strOrNull(2),
    series = strOrNull(3),
    language = strOrNull(4),
    tags = strOrNull(5)?.let(typeConv::toStringList),
    customCoverPage = intOrNull(6),
    updatedAt = lngOrNull(7),
)

internal fun List<Any?>.toSeriesSkipRule(): SeriesSkipRuleEntity = SeriesSkipRuleEntity(
    siteId = str(0),
    seriesKey = str(1),
    introStartMs = lng(2),
    introEndMs = lng(3),
    outroStartMs = lng(4),
    autoSkip = bool(5),
    updatedAt = lng(6),
)

internal fun List<Any?>.toFavoriteFolder(): FavoriteFolderEntity = FavoriteFolderEntity(
    id = str(0),
    name = str(1),
    position = intVal(2),
    createdAt = lng(3),
    updatedAt = lng(4),
)

internal fun List<Any?>.toFavoriteFolderItem(): FavoriteFolderItemEntity = FavoriteFolderItemEntity(
    folderId = str(0),
    siteId = str(1),
    kind = mediaConv.toFavoriteKind(str(2)),
    targetId = str(3),
    addedAt = lng(4),
)

internal fun List<Any?>.toMediaAuthorOverride(): MediaAuthorOverrideEntity = MediaAuthorOverrideEntity(
    siteId = str(0),
    mediaId = str(1),
    authorsJson = str(2),
    updatedAt = lng(3),
)

internal fun List<Any?>.toMediaTagOverride(): MediaTagOverrideEntity = MediaTagOverrideEntity(
    siteId = str(0),
    mediaId = str(1),
    tagsJson = str(2),
    updatedAt = lng(3),
)

internal fun List<Any?>.toNovelPreferences(): NovelPreferencesEntity = NovelPreferencesEntity(
    siteId = str(0),
    mediaId = str(1),
    fontSizeSp = intVal(2),
    lineHeight = flt(3),
    paragraphSpacingDp = intVal(4),
    paragraphIndentChars = intVal(5),
    horizontalMarginDp = intVal(6),
    readingDirection = str(7),
    themeId = str(8),
    keepScreenOn = bool(9),
    brightnessPercent = intVal(10),
    autoScrollSpeedDp = intVal(11),
)

internal fun List<Any?>.toNovelAnnotation(): NovelAnnotationEntity = NovelAnnotationEntity(
    id = lng(0),
    siteId = str(1),
    mediaId = str(2),
    chapterId = str(3),
    chapterTitle = str(4),
    chapterIndex = intVal(5),
    blockIndex = intVal(6),
    startOffset = intVal(7),
    endOffset = intVal(8),
    textExcerpt = strOrNull(9),
    note = strOrNull(10),
    color = strOrNull(11),
    createdAt = lng(12),
    updatedAt = lng(13),
)

internal fun List<Any?>.toReadingSession(): ReadingSessionEntity = ReadingSessionEntity(
    id = lng(0),
    siteId = str(1),
    mediaId = str(2),
    mediaTitle = str(3),
    mediaKind = str(4),
    startedAt = lng(5),
    durationMs = lng(6),
    pagesRead = intVal(7),
)

// Projections (column order verified against rust/raven-parsers/src/database/queries.rs)

internal fun List<Any?>.toDownloadCatalogRow(): DownloadCatalogRow = DownloadCatalogRow(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
    url = str(3),
    title = str(4),
    coverUrl = str(5),
    kind = mediaConv.toDownloadKind(str(6)),
    status = mediaConv.toDownloadStatus(str(7)),
    createdAt = lng(8),
    updatedAt = lng(9),
)

internal fun List<Any?>.toDownloadOrganizationRow(): DownloadOrganizationRow = DownloadOrganizationRow(
    id = str(0),
    pinnedKeep = bool(1),
    groupName = str(2),
)

internal fun List<Any?>.toProgressIdentity(): ProgressIdentity = ProgressIdentity(
    siteId = str(0),
    mediaId = str(1),
    seriesId = strOrNull(2),
)

internal fun List<Any?>.toImageIdentity(): ImageIdentity = ImageIdentity(
    id = str(0),
    siteId = str(1),
    mediaId = str(2),
)

internal fun List<Any?>.toFavoriteIdentity(): FavoriteIdentity = FavoriteIdentity(
    siteId = str(0),
    kind = mediaConv.toFavoriteKind(str(1)),
    targetId = str(2),
)

internal fun List<Any?>.toShelfSummaryItem(): ShelfSummaryItem = ShelfSummaryItem(
    shelfId = str(0),
    siteId = str(1),
    mediaId = str(2),
    coverUrl = str(3),
    completed = bool(4),
)

internal fun List<Any?>.toPrivateLibraryIdentity(): PrivateLibraryIdentity = PrivateLibraryIdentity(
    siteId = strOrNull(0),
    targetId = str(1),
)

internal fun List<Any?>.toGalleryQueueRow(): GalleryQueueRow = GalleryQueueRow(
    item = toDownloadItem(),
    runnableCount = intVal(27),
    primary = bool(28),
    next = bool(29),
)

internal fun List<Any?>.toGalleryPriorityRow(): GalleryPriorityRow = GalleryPriorityRow(
    id = str(0),
    priority = intVal(1),
)

internal fun List<Any?>.toLibrarySearchCandidate(): LibrarySearchCandidate = LibrarySearchCandidate(
    hit = LibrarySearchRow(
        rowId = lng(0),
        source = str(1),
        siteId = str(2),
        targetId = str(3),
        mediaId = str(4),
        kind = str(5),
        title = str(6),
        subtitle = str(7),
        url = str(8),
        pageNumber = intVal(9),
        positionMs = lng(10),
    ),
    shelfSite = strOrNull(11),
    shelfFilter = strOrNull(12),
)
