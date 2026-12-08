package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class PlaybackPreferences(
    val siteId: SiteId? = null,
    val defaultSpeed: Float = 1.0f,
    val longPressSpeed: Float = 2.0f,
    val seekStepSeconds: Int = 10,
    val gestureSensitivitySeconds: Int = PlayerGestureLimits.DEFAULT,
    val preferredQuality: String = "auto",
    val autoFullscreen: Boolean = false,
    val autoDownload: Boolean = false,
    val subtitleOffsetMs: Int = 0,
)

@Serializable
enum class ReaderMode {
    STRIP,
    LTR,
    RTL,
    SPREAD,
}

@Serializable
enum class ReaderFit {
    WIDTH,
    HEIGHT,
    ORIGINAL,
}

@Serializable
enum class ReaderStartPosition {
    RESUME,
    FIRST,
    LAST,
}

/**
 * GPU color-matrix filters applied on the reader draw stage.
 *
 * Converted to a Compose `ColorFilter` at composition time, so switching filters never
 * re-decodes or copies page bitmaps.
 */
@Serializable
enum class ReaderColorFilter {
    NONE,
    WARM_EYE_CARE,
    GRAYSCALE,
    INVERT,
}

@Serializable
data class ReaderPreferences(
    val siteId: SiteId? = null,
    val mediaId: String? = null,
    val mode: ReaderMode = ReaderMode.STRIP,
    val fit: ReaderFit = ReaderFit.WIDTH,
    val startPosition: ReaderStartPosition = ReaderStartPosition.RESUME,
    val cropPercent: Int = 0,
    val combineCover: Boolean = false,
    val preferOriginalImages: Boolean = false,
    val volumeKeyPaging: Boolean = false,
    val reverseVolumeKeys: Boolean = false,
    val keepScreenOn: Boolean = true,
    val brightnessPercent: Int = -1,
    val colorFilter: ReaderColorFilter = ReaderColorFilter.NONE,
    /** `0..100` filter strength; `100` = full matrix, `0` = identity. */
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
    /** Reader background palette id (`OBSIDIAN` / `PAPER` / ...); a plain string so skins are data, not schema. */
    val backgroundPalette: String = "OBSIDIAN",
    /** Comic page-turn animation id (`SLIDE` / `FADE` / `NONE`); independent of the global novel animation. */
    val pageAnimation: String = "SLIDE",
    /** JSON tap-zone action map; `null` keeps [tapZonePreset] behavior. */
    val tapZoneActions: String? = null,
)

/**
 * Local offline intro/outro skip rule per `(siteId, seriesKey)`.
 */
@Serializable
data class SeriesSkipRule(
    val siteId: SiteId,
    val seriesKey: String,
    val introStartMs: Long = 0L,
    val introEndMs: Long = 0L,
    val outroStartMs: Long = 0L,
    val autoSkip: Boolean = true,
    val updatedAt: Long = 0L,
)
