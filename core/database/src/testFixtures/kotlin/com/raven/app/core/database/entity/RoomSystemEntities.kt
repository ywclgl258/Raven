package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.StorageLocation

@Entity(
    tableName = "download_items",
    indices = [
        Index(
            value = ["status", "priority", "updated_at"],
            orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.DESC],
        ),
        Index(
            value = ["status", "priority", "created_at"],
            orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.DESC],
        ),
        Index(value = ["site_id", "media_id"]),
    ],
)
data class RoomDownloadItemEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "kind") val kind: DownloadKind,
    @ColumnInfo(name = "status") val status: DownloadStatus,
    @ColumnInfo(name = "quality") val quality: String?,
    @ColumnInfo(name = "group_name") val groupName: String,
    @ColumnInfo(name = "progress_fraction") val progressFraction: Float,
    @ColumnInfo(name = "completed_units") val completedUnits: Int,
    @ColumnInfo(name = "total_units") val totalUnits: Int,
    @ColumnInfo(name = "downloaded_bytes") val downloadedBytes: Long,
    @ColumnInfo(name = "total_bytes") val totalBytes: Long?,
    @ColumnInfo(name = "selected_pages") val selectedPages: List<Int>,
    @ColumnInfo(name = "error_category") val errorCategory: DownloadErrorCategory?,
    @ColumnInfo(name = "error_message") val errorMessage: String?,
    @ColumnInfo(name = "retry_at_epoch_ms") val retryAtEpochMs: Long?,
    @ColumnInfo(name = "priority") val priority: Int,
    @ColumnInfo(name = "storage_location") val storageLocation: StorageLocation,
    @ColumnInfo(name = "local_path") val localPath: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "pinned_keep", defaultValue = "0") val pinnedKeep: Boolean,
    @ColumnInfo(name = "is_site_download") val isSiteDownload: Boolean?,
    @ColumnInfo(name = "tags_json", defaultValue = "'[]'") val tagsJson: String,
) {
    fun toRecord() = DownloadItemEntity(
        id = id,
        siteId = siteId,
        mediaId = mediaId,
        url = url,
        title = title,
        coverUrl = coverUrl,
        kind = kind,
        status = status,
        quality = quality,
        groupName = groupName,
        progressFraction = progressFraction,
        completedUnits = completedUnits,
        totalUnits = totalUnits,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        selectedPages = selectedPages,
        errorCategory = errorCategory,
        errorMessage = errorMessage,
        retryAtEpochMs = retryAtEpochMs,
        priority = priority,
        storageLocation = storageLocation,
        localPath = localPath,
        createdAt = createdAt,
        updatedAt = updatedAt,
        pinnedKeep = pinnedKeep,
        isSiteDownload = isSiteDownload,
        tagsJson = tagsJson,
    )
}

internal fun DownloadItemEntity.toRoomRow() = RoomDownloadItemEntity(
    id = id,
    siteId = siteId,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    kind = kind,
    status = status,
    quality = quality,
    groupName = groupName,
    progressFraction = progressFraction,
    completedUnits = completedUnits,
    totalUnits = totalUnits,
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
    selectedPages = selectedPages,
    errorCategory = errorCategory,
    errorMessage = errorMessage,
    retryAtEpochMs = retryAtEpochMs,
    priority = priority,
    storageLocation = storageLocation,
    localPath = localPath,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinnedKeep = pinnedKeep,
    isSiteDownload = isSiteDownload,
    tagsJson = tagsJson,
)

@Entity(
    tableName = "playback_preferences",
)
data class RoomPlaybackPreferencesEntity(
    @PrimaryKey @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "default_speed") val defaultSpeed: Float,
    @ColumnInfo(name = "long_press_speed") val longPressSpeed: Float,
    @ColumnInfo(name = "seek_step_seconds") val seekStepSeconds: Int,
    @ColumnInfo(name = "gesture_sensitivity_seconds") val gestureSensitivitySeconds: Int,
    @ColumnInfo(name = "preferred_quality") val preferredQuality: String,
    @ColumnInfo(name = "auto_fullscreen") val autoFullscreen: Boolean,
    @ColumnInfo(name = "auto_download") val autoDownload: Boolean,
    @ColumnInfo(name = "subtitle_offset_ms", defaultValue = "0") val subtitleOffsetMs: Int,
) {
    fun toRecord() = PlaybackPreferencesEntity(
        siteId = siteId,
        defaultSpeed = defaultSpeed,
        longPressSpeed = longPressSpeed,
        seekStepSeconds = seekStepSeconds,
        gestureSensitivitySeconds = gestureSensitivitySeconds,
        preferredQuality = preferredQuality,
        autoFullscreen = autoFullscreen,
        autoDownload = autoDownload,
        subtitleOffsetMs = subtitleOffsetMs,
    )
}

internal fun PlaybackPreferencesEntity.toRoomRow() = RoomPlaybackPreferencesEntity(
    siteId = siteId,
    defaultSpeed = defaultSpeed,
    longPressSpeed = longPressSpeed,
    seekStepSeconds = seekStepSeconds,
    gestureSensitivitySeconds = gestureSensitivitySeconds,
    preferredQuality = preferredQuality,
    autoFullscreen = autoFullscreen,
    autoDownload = autoDownload,
    subtitleOffsetMs = subtitleOffsetMs,
)

@Entity(
    tableName = "reader_preferences",
    primaryKeys = ["site_id", "media_id"],
    indices = [
        Index(value = ["site_id"]),
    ],
)
data class RoomReaderPreferencesEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "mode") val mode: ReaderMode,
    @ColumnInfo(name = "fit") val fit: ReaderFit,
    @ColumnInfo(name = "start_position") val startPosition: ReaderStartPosition,
    @ColumnInfo(name = "crop_percent") val cropPercent: Int,
    @ColumnInfo(name = "combine_cover") val combineCover: Boolean,
    @ColumnInfo(name = "prefer_original_images") val preferOriginalImages: Boolean,
    @ColumnInfo(name = "volume_key_paging") val volumeKeyPaging: Boolean,
    @ColumnInfo(name = "reverse_volume_keys") val reverseVolumeKeys: Boolean,
    @ColumnInfo(name = "keep_screen_on") val keepScreenOn: Boolean,
    @ColumnInfo(name = "brightness_percent") val brightnessPercent: Int,
    @ColumnInfo(name = "color_filter", defaultValue = "'NONE'") val colorFilter: String,
    @ColumnInfo(name = "color_filter_intensity", defaultValue = "100") val colorFilterIntensity: Int,
    @ColumnInfo(name = "auto_trim_margins", defaultValue = "0") val autoTrimMargins: Boolean,
    @ColumnInfo(name = "auto_scroll_speed_dp", defaultValue = "80") val autoScrollSpeedDp: Int,
    @ColumnInfo(name = "spread_page_offset", defaultValue = "0") val spreadPageOffset: Int,
    @ColumnInfo(name = "spread_solo_wide_pages", defaultValue = "1") val spreadSoloWidePages: Boolean,
    @ColumnInfo(name = "spread_page_shift", defaultValue = "0") val spreadPageShift: Int,
    @ColumnInfo(name = "tap_zone_preset", defaultValue = "'CLASSIC'") val tapZonePreset: String,
    @ColumnInfo(name = "strip_page_gap_dp", defaultValue = "0") val stripPageGapDp: Int,
    @ColumnInfo(name = "smart_edge_background", defaultValue = "0") val smartEdgeBackground: Boolean,
    @ColumnInfo(name = "auto_webtoon_detect", defaultValue = "1") val autoWebtoonDetect: Boolean,
    @ColumnInfo(name = "background_palette", defaultValue = "'OBSIDIAN'") val backgroundPalette: String,
    @ColumnInfo(name = "page_animation", defaultValue = "'SLIDE'") val pageAnimation: String,
    @ColumnInfo(name = "tap_zone_actions") val tapZoneActions: String?,
) {
    fun toRecord() = ReaderPreferencesEntity(
        siteId = siteId,
        mediaId = mediaId,
        mode = mode,
        fit = fit,
        startPosition = startPosition,
        cropPercent = cropPercent,
        combineCover = combineCover,
        preferOriginalImages = preferOriginalImages,
        volumeKeyPaging = volumeKeyPaging,
        reverseVolumeKeys = reverseVolumeKeys,
        keepScreenOn = keepScreenOn,
        brightnessPercent = brightnessPercent,
        colorFilter = colorFilter,
        colorFilterIntensity = colorFilterIntensity,
        autoTrimMargins = autoTrimMargins,
        autoScrollSpeedDp = autoScrollSpeedDp,
        spreadPageOffset = spreadPageOffset,
        spreadSoloWidePages = spreadSoloWidePages,
        spreadPageShift = spreadPageShift,
        tapZonePreset = tapZonePreset,
        stripPageGapDp = stripPageGapDp,
        smartEdgeBackground = smartEdgeBackground,
        autoWebtoonDetect = autoWebtoonDetect,
        backgroundPalette = backgroundPalette,
        pageAnimation = pageAnimation,
        tapZoneActions = tapZoneActions,
    )
}

internal fun ReaderPreferencesEntity.toRoomRow() = RoomReaderPreferencesEntity(
    siteId = siteId,
    mediaId = mediaId,
    mode = mode,
    fit = fit,
    startPosition = startPosition,
    cropPercent = cropPercent,
    combineCover = combineCover,
    preferOriginalImages = preferOriginalImages,
    volumeKeyPaging = volumeKeyPaging,
    reverseVolumeKeys = reverseVolumeKeys,
    keepScreenOn = keepScreenOn,
    brightnessPercent = brightnessPercent,
    colorFilter = colorFilter,
    colorFilterIntensity = colorFilterIntensity,
    autoTrimMargins = autoTrimMargins,
    autoScrollSpeedDp = autoScrollSpeedDp,
    spreadPageOffset = spreadPageOffset,
    spreadSoloWidePages = spreadSoloWidePages,
    spreadPageShift = spreadPageShift,
    tapZonePreset = tapZonePreset,
    stripPageGapDp = stripPageGapDp,
    smartEdgeBackground = smartEdgeBackground,
    autoWebtoonDetect = autoWebtoonDetect,
    backgroundPalette = backgroundPalette,
    pageAnimation = pageAnimation,
    tapZoneActions = tapZoneActions,
)

@Entity(
    tableName = "series_skip_rules",
    primaryKeys = ["site_id", "series_key"],
)
data class RoomSeriesSkipRuleEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "series_key") val seriesKey: String,
    @ColumnInfo(name = "intro_start_ms", defaultValue = "0") val introStartMs: Long,
    @ColumnInfo(name = "intro_end_ms", defaultValue = "0") val introEndMs: Long,
    @ColumnInfo(name = "outro_start_ms", defaultValue = "0") val outroStartMs: Long,
    @ColumnInfo(name = "auto_skip", defaultValue = "1") val autoSkip: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = SeriesSkipRuleEntity(
        siteId = siteId,
        seriesKey = seriesKey,
        introStartMs = introStartMs,
        introEndMs = introEndMs,
        outroStartMs = outroStartMs,
        autoSkip = autoSkip,
        updatedAt = updatedAt,
    )
}

internal fun SeriesSkipRuleEntity.toRoomRow() = RoomSeriesSkipRuleEntity(
    siteId = siteId,
    seriesKey = seriesKey,
    introStartMs = introStartMs,
    introEndMs = introEndMs,
    outroStartMs = outroStartMs,
    autoSkip = autoSkip,
    updatedAt = updatedAt,
)

@Entity(
    tableName = "browse_positions",
    indices = [
        Index(value = ["updated_at"], orders = [Index.Order.DESC]),
    ],
)
data class RoomBrowsePositionEntity(
    @PrimaryKey @ColumnInfo(name = "position_key") val positionKey: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "work_id") val workId: String,
    @ColumnInfo(name = "through_page") val throughPage: Int,
    @ColumnInfo(name = "shelf_id") val shelfId: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = BrowsePositionEntity(
        positionKey = positionKey,
        siteId = siteId,
        workId = workId,
        throughPage = throughPage,
        shelfId = shelfId,
        updatedAt = updatedAt,
    )
}

internal fun BrowsePositionEntity.toRoomRow() = RoomBrowsePositionEntity(
    positionKey = positionKey,
    siteId = siteId,
    workId = workId,
    throughPage = throughPage,
    shelfId = shelfId,
    updatedAt = updatedAt,
)
