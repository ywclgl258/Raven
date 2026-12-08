package com.raven.app.core.database.mapper

import java.util.Locale
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.PlayerGestureLimits
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationEntry

fun PlaybackPreferences.sanitized(): PlaybackPreferences = copy(
    defaultSpeed = defaultSpeed.coerceIn(0.25f, 3.0f),
    longPressSpeed = longPressSpeed.coerceIn(1.0f, 4.0f),
    seekStepSeconds = seekStepSeconds.coerceIn(5, 60),
    gestureSensitivitySeconds = PlayerGestureLimits.clamp(gestureSensitivitySeconds),
    preferredQuality = preferredQuality.trim().ifBlank { "auto" },
    subtitleOffsetMs = subtitleOffsetMs.coerceIn(-10_000, 10_000),
)

fun PlaybackPreferences.toEntity(): PlaybackPreferencesEntity {
    val clean = sanitized()
    return PlaybackPreferencesEntity(
        siteId = clean.siteId?.value ?: PlaybackPreferencesEntity.GLOBAL_SITE_ID,
        defaultSpeed = clean.defaultSpeed,
        longPressSpeed = clean.longPressSpeed,
        seekStepSeconds = clean.seekStepSeconds,
        gestureSensitivitySeconds = clean.gestureSensitivitySeconds,
        preferredQuality = clean.preferredQuality,
        autoFullscreen = clean.autoFullscreen,
        autoDownload = clean.autoDownload,
        subtitleOffsetMs = clean.subtitleOffsetMs,
    )
}

fun PlaybackPreferencesEntity.toDomain(): PlaybackPreferences = PlaybackPreferences(
    siteId = siteId.takeUnless { it == PlaybackPreferencesEntity.GLOBAL_SITE_ID || it.isBlank() }
        ?.let(::SiteId),
    defaultSpeed = defaultSpeed,
    longPressSpeed = longPressSpeed,
    seekStepSeconds = seekStepSeconds,
    gestureSensitivitySeconds = gestureSensitivitySeconds,
    preferredQuality = preferredQuality,
    autoFullscreen = autoFullscreen,
    autoDownload = autoDownload,
    subtitleOffsetMs = subtitleOffsetMs,
)

fun ReaderPreferences.sanitized(): ReaderPreferences = copy(
    mediaId = mediaId?.takeIf(String::isNotBlank),
    cropPercent = cropPercent.coerceIn(0, 20),
    brightnessPercent = brightnessPercent.coerceIn(-1, 100),
    colorFilterIntensity = colorFilterIntensity.coerceIn(0, 100),
    autoScrollSpeedDp = autoScrollSpeedDp.coerceIn(20, 300),
    spreadPageOffset = spreadPageOffset.coerceIn(0, 1),
    spreadPageShift = spreadPageShift.coerceIn(0, 1),
    tapZonePreset = tapZonePreset.trim().uppercase(Locale.ROOT).ifBlank { "CLASSIC" },
    stripPageGapDp = stripPageGapDp.coerceIn(0, 48),
    backgroundPalette = backgroundPalette.trim().uppercase(Locale.ROOT).ifBlank { ReaderPreferencesEntity.DEFAULT_BACKGROUND_PALETTE },
    pageAnimation = pageAnimation.trim().uppercase(Locale.ROOT).ifBlank { ReaderPreferencesEntity.DEFAULT_PAGE_ANIMATION },
    tapZoneActions = tapZoneActions?.trim()?.takeIf(String::isNotEmpty),
)

fun ReaderPreferences.toEntity(): ReaderPreferencesEntity {
    val clean = sanitized()
    return ReaderPreferencesEntity(
        siteId = clean.siteId?.value ?: ReaderPreferencesEntity.GLOBAL_SITE_ID,
        mediaId = clean.mediaId ?: ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        mode = clean.mode,
        fit = clean.fit,
        startPosition = clean.startPosition,
        cropPercent = clean.cropPercent,
        combineCover = clean.combineCover,
        preferOriginalImages = clean.preferOriginalImages,
        volumeKeyPaging = clean.volumeKeyPaging,
        reverseVolumeKeys = clean.reverseVolumeKeys,
        keepScreenOn = clean.keepScreenOn,
        brightnessPercent = clean.brightnessPercent,
        colorFilter = clean.colorFilter.name,
        colorFilterIntensity = clean.colorFilterIntensity,
        autoTrimMargins = clean.autoTrimMargins,
        autoScrollSpeedDp = clean.autoScrollSpeedDp,
        spreadPageOffset = clean.spreadPageOffset,
        spreadSoloWidePages = clean.spreadSoloWidePages,
        spreadPageShift = clean.spreadPageShift,
        tapZonePreset = clean.tapZonePreset,
        stripPageGapDp = clean.stripPageGapDp,
        smartEdgeBackground = clean.smartEdgeBackground,
        autoWebtoonDetect = clean.autoWebtoonDetect,
        backgroundPalette = clean.backgroundPalette,
        pageAnimation = clean.pageAnimation,
        tapZoneActions = clean.tapZoneActions,
    )
}

fun ReaderPreferencesEntity.toDomain(): ReaderPreferences = ReaderPreferences(
    siteId = siteId.takeUnless { it == ReaderPreferencesEntity.GLOBAL_SITE_ID || it.isBlank() }
        ?.let(::SiteId),
    mediaId = mediaId.takeIf(String::isNotBlank),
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
    colorFilter = ReaderColorFilter.entries.firstOrNull { it.name == colorFilter } ?: ReaderColorFilter.NONE,
    colorFilterIntensity = colorFilterIntensity.coerceIn(0, 100),
    autoTrimMargins = autoTrimMargins,
    autoScrollSpeedDp = autoScrollSpeedDp.coerceIn(20, 300),
    spreadPageOffset = spreadPageOffset.coerceIn(0, 1),
    spreadSoloWidePages = spreadSoloWidePages,
    spreadPageShift = spreadPageShift.coerceIn(0, 1),
    tapZonePreset = tapZonePreset.trim().uppercase(Locale.ROOT).ifBlank { "CLASSIC" },
    stripPageGapDp = stripPageGapDp.coerceIn(0, 48),
    smartEdgeBackground = smartEdgeBackground,
    autoWebtoonDetect = autoWebtoonDetect,
    backgroundPalette = backgroundPalette,
    pageAnimation = pageAnimation,
    tapZoneActions = tapZoneActions,
)

fun SeriesSkipRule.toEntity(): SeriesSkipRuleEntity = SeriesSkipRuleEntity(
    siteId = siteId.value,
    seriesKey = seriesKey.trim(),
    introStartMs = introStartMs.coerceAtLeast(0L),
    introEndMs = introEndMs.coerceAtLeast(0L),
    outroStartMs = outroStartMs.coerceAtLeast(0L),
    autoSkip = autoSkip,
    updatedAt = updatedAt.coerceAtLeast(0L),
)

fun SeriesSkipRuleEntity.toDomain(): SeriesSkipRule = SeriesSkipRule(
    siteId = SiteId(siteId),
    seriesKey = seriesKey,
    introStartMs = introStartMs,
    introEndMs = introEndMs,
    outroStartMs = outroStartMs,
    autoSkip = autoSkip,
    updatedAt = updatedAt,
)

fun BrowsePosition.toEntity(): BrowsePositionEntity = BrowsePositionEntity(
    positionKey = positionKey,
    siteId = siteId?.value.orEmpty(),
    workId = workId,
    throughPage = throughPage.coerceAtLeast(1),
    shelfId = shelfId,
    updatedAt = updatedAt,
)

fun BrowsePositionEntity.toDomain(): BrowsePosition = BrowsePosition(
    positionKey = positionKey,
    siteId = siteId.takeIf(String::isNotBlank)?.let(::SiteId),
    workId = workId,
    throughPage = throughPage,
    shelfId = shelfId,
    updatedAt = updatedAt,
)

fun TagTranslationEntry.toEntity(): TagTranslationEntity = TagTranslationEntity(
    namespace = namespace.trim().lowercase(Locale.ROOT),
    rawSlug = rawSlug.trim().lowercase(Locale.ROOT),
    source = source,
    chineseName = chineseName.trim(),
    intro = intro.trim(),
    updatedAt = updatedAt.coerceAtLeast(0L),
)

fun TagTranslationEntity.toDomain(): TagTranslationEntry = TagTranslationEntry(
    namespace = namespace,
    rawSlug = rawSlug,
    source = source,
    chineseName = chineseName,
    intro = intro,
    updatedAt = updatedAt,
)
