package com.raven.app.core.database.entity

import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.StorageLocation

data class DownloadItemEntity(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val kind: DownloadKind,
    val status: DownloadStatus,
    val quality: String?,
    val groupName: String,
    val progressFraction: Float,
    val completedUnits: Int,
    val totalUnits: Int,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val selectedPages: List<Int>,
    val errorCategory: DownloadErrorCategory?,
    val errorMessage: String?,
    val retryAtEpochMs: Long?,
    val priority: Int,
    val storageLocation: StorageLocation,
    val localPath: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val pinnedKeep: Boolean = false,
    val isSiteDownload: Boolean? = null,
    val tagsJson: String = "[]",
)

data class PlaybackPreferencesEntity(
    val siteId: String,
    val defaultSpeed: Float,
    val longPressSpeed: Float,
    val seekStepSeconds: Int,
    val gestureSensitivitySeconds: Int,
    val preferredQuality: String,
    val autoFullscreen: Boolean,
    val autoDownload: Boolean,
    val subtitleOffsetMs: Int = 0,
) {
    companion object {
        const val GLOBAL_SITE_ID: String = "*"
    }
}

data class ReaderPreferencesEntity(
    val siteId: String,
    val mediaId: String,
    val mode: ReaderMode,
    val fit: ReaderFit,
    val startPosition: ReaderStartPosition,
    val cropPercent: Int,
    val combineCover: Boolean,
    val preferOriginalImages: Boolean,
    val volumeKeyPaging: Boolean,
    val reverseVolumeKeys: Boolean,
    val keepScreenOn: Boolean,
    val brightnessPercent: Int,
    val colorFilter: String = "NONE",
    val colorFilterIntensity: Int = 100,
    val autoTrimMargins: Boolean = false,
    val autoScrollSpeedDp: Int = 80,
    val spreadPageOffset: Int = 0,
    val spreadSoloWidePages: Boolean = true,
    val spreadPageShift: Int = 0,
    val tapZonePreset: String = "CLASSIC",
    val stripPageGapDp: Int = 0,
    val smartEdgeBackground: Boolean = false,
    val autoWebtoonDetect: Boolean = true,
    val backgroundPalette: String = "OBSIDIAN",
    val pageAnimation: String = "SLIDE",
    val tapZoneActions: String? = null,
) {
    companion object {
        const val GLOBAL_SITE_ID: String = "*"
        const val SITE_DEFAULT_MEDIA_ID: String = ""
        const val DEFAULT_BACKGROUND_PALETTE: String = "OBSIDIAN"
        const val DEFAULT_PAGE_ANIMATION: String = "SLIDE"
        const val MAX_PALETTE_LENGTH: Int = 32
        const val MAX_ANIMATION_LENGTH: Int = 16
        const val MAX_TAP_ZONE_ACTIONS_LENGTH: Int = 2_048
    }
}

data class SeriesSkipRuleEntity(
    val siteId: String,
    val seriesKey: String,
    val introStartMs: Long = 0L,
    val introEndMs: Long = 0L,
    val outroStartMs: Long = 0L,
    val autoSkip: Boolean = true,
    val updatedAt: Long,
)

data class BrowsePositionEntity(
    val positionKey: String,
    val siteId: String,
    val workId: String,
    val throughPage: Int,
    val shelfId: String,
    val updatedAt: Long,
)
