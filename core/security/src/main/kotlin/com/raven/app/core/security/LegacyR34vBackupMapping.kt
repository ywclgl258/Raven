package com.raven.app.core.security

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Lossless value mapping helpers shared by the legacy R34V adapter. */

internal val legacyJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = false
}

internal inline fun <reified T> legacyRecordId(kind: String, record: T, occurrences: MutableMap<String, Int>): String {
    val encoded = legacyJson.encodeToString(record)
    val ordinal = occurrences.getOrDefault(encoded, 0)
    occurrences[encoded] = ordinal + 1
    return UUID.nameUUIDFromBytes("R34V:$kind:$ordinal:$encoded".toByteArray(Charsets.UTF_8)).toString()
}

internal fun legacyNormalizeEntryKey(key: String): String {
    val parts = key.split(':')
    return if (parts.size == 3 && parts[1] == "gallery") {
        "${parts[0]}:${parts[2]}"
    } else {
        key
    }
}

internal fun legacyResolveUrl(
    siteId: SiteId,
    rawPathOrUrl: String,
    fallbackId: String,
    registry: SiteRegistry,
): String {
    val trimmed = rawPathOrUrl.trim()
    if (siteId.isLocal) {
        if (trimmed.isNotEmpty()) return trimmed
        return if (fallbackId.isNotBlank()) "r34local://$fallbackId" else ""
    }
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
    }
    if (trimmed.startsWith('/')) {
        val base = registry.get(siteId)?.descriptor?.baseUrl
            ?: SiteId.RETIRED_HOSTS[siteId]?.let { "https://$it" }
        if (!base.isNullOrBlank()) return "$base$trimmed"
    }
    return trimmed
}

internal fun legacyMediaKind(siteId: SiteId, legacyMediaKind: String?, registry: SiteRegistry): MediaKind {
    val primary = registry.get(siteId)?.descriptor?.primaryKind
    if (legacyMediaKind.equals("GALLERY", ignoreCase = true)) {
        return when (primary) {
            MediaKind.PHOTO -> MediaKind.PHOTO
            MediaKind.SERIAL_COMIC -> MediaKind.SERIAL_COMIC
            else -> MediaKind.COMIC
        }
    }
    if (legacyMediaKind.equals("VIDEO", ignoreCase = true)) {
        return MediaKind.VIDEO
    }
    return primary ?: when {
        siteId in SiteId.PHOTO_SITES -> MediaKind.PHOTO
        siteId in SiteId.SERIAL_COMIC_SITES -> MediaKind.SERIAL_COMIC
        siteId in SiteId.COMIC_SITES -> MediaKind.COMIC
        else -> MediaKind.VIDEO
    }
}

internal fun legacyFavoriteKind(rawKind: String, siteId: SiteId, registry: SiteRegistry): FavoriteKind = when (rawKind) {
    "video" -> FavoriteKind.VIDEO
    "gallery" -> {
        val primary = registry.get(siteId)?.descriptor?.primaryKind
        if (primary == MediaKind.PHOTO || siteId in SiteId.PHOTO_SITES) FavoriteKind.PHOTO else FavoriteKind.COMIC
    }
    "character" -> FavoriteKind.CHARACTER
    "model" -> FavoriteKind.AUTHOR
    "tag" -> FavoriteKind.TAG
    else -> throw BackupValidationException("旧版收藏类型无效：$rawKind")
}

internal fun legacyComicLanguage(raw: String): ComicLanguage? = when (raw) {
    "ALL" -> ComicLanguage.ALL
    "CHINESE" -> ComicLanguage.CHINESE
    "JAPANESE" -> ComicLanguage.JAPANESE
    "CHINESE_JAPANESE", "CHINESE_AND_JAPANESE" -> ComicLanguage.CHINESE_AND_JAPANESE
    else -> null
}

internal fun legacyCategoryOrNull(raw: String): MediaKind? = when (raw.trim().uppercase(Locale.ROOT)) {
    "" -> null
    "VIDEO" -> MediaKind.VIDEO
    "COMIC" -> MediaKind.COMIC
    "PHOTO" -> MediaKind.PHOTO
    else -> throw BackupValidationException("旧版站点分类无效：$raw")
}

internal fun legacyScope(raw: String?): SearchScope = when (raw?.trim()?.uppercase(Locale.ROOT)) {
    "TAG" -> SearchScope.TAG
    "MODEL" -> SearchScope.AUTHOR
    "CHARACTER" -> SearchScope.CHARACTER
    else -> SearchScope.ALL
}

internal fun legacyFilter(
    filter: LegacyAdvancedFilter,
    includeTags: List<String>,
    excludeTags: List<String>,
): AdvancedSearchFilters = AdvancedSearchFilters(
    includeTags = includeTags,
    excludeTags = excludeTags,
    category = filter.category.takeIf { it.isNotBlank() },
    brand = filter.brand.takeIf { it.isNotBlank() },
    year = filter.year.takeIf { it > 0 },
    month = filter.month.takeIf { it > 0 },
    minDurationMinutes = filter.minDurationSec.takeIf { it > 0 }?.let { (it + 59) / 60 },
    maxDurationMinutes = filter.maxDurationSec.takeIf { it > 0 }?.let { (it + 59) / 60 },
    minPages = filter.minPages.takeIf { it > 0 },
    maxPages = filter.maxPages.takeIf { it > 0 },
    minRating = filter.minRating.takeIf { it > 0 },
)

internal fun legacyReaderMode(raw: String): ReaderMode = when (raw.trim().uppercase(Locale.ROOT)) {
    "STRIP" -> ReaderMode.STRIP
    "LEFT_TO_RIGHT", "LTR" -> ReaderMode.LTR
    "RIGHT_TO_LEFT", "RTL" -> ReaderMode.RTL
    "SPREAD" -> ReaderMode.SPREAD
    else -> throw BackupValidationException("旧版阅读模式无效：$raw")
}

internal fun legacyReaderFit(raw: String): ReaderFit = when (raw.trim().uppercase(Locale.ROOT)) {
    "WIDTH", "" -> ReaderFit.WIDTH
    "HEIGHT" -> ReaderFit.HEIGHT
    "ORIGINAL" -> ReaderFit.ORIGINAL
    else -> throw BackupValidationException("旧版阅读适应模式无效：$raw")
}

internal fun legacyReaderStart(raw: String): ReaderStartPosition = when (raw.trim().uppercase(Locale.ROOT)) {
    "RESUME", "" -> ReaderStartPosition.RESUME
    "FIRST" -> ReaderStartPosition.FIRST
    "LAST" -> ReaderStartPosition.LAST
    else -> throw BackupValidationException("旧版阅读起始位置无效：$raw")
}

internal fun legacyToMediaItem(v: LegacyVideo, siteId: SiteId, registry: SiteRegistry): MediaItem = MediaItem(
    siteId = siteId,
    id = v.id,
    url = legacyResolveUrl(siteId, v.url, v.id, registry),
    kind = legacyMediaKind(siteId, v.mediaKind, registry),
    title = v.title,
    coverUrl = v.thumb,
    coverAspectRatio = if (v.thumbWidth > 0 && v.thumbHeight > 0) {
        (v.thumbWidth.toFloat() / v.thumbHeight.toFloat()).coerceIn(0.45f, 1.8f)
    } else {
        null
    },
    durationSeconds = legacyDurationSeconds(v.duration),
    tags = v.tagSlugs.orEmpty().map { TagRef(slug = it) },
    previewUrl = v.preview.takeIf { it.isNotBlank() },
)

internal fun legacyDurationSeconds(raw: String): Int? {
    if (raw.isBlank()) return null
    val parts = raw.trim().split(':')
    if (parts.size !in 1..3 || parts.any { it.toIntOrNull() == null }) return null
    var total = 0
    for (p in parts) {
        total = total * 60 + p.toInt()
    }
    return total.takeIf { it > 0 }
}

/** Merges site-level reader modes/behaviors with per-book reader preferences. */
internal fun mapLegacyReaderPreferences(personal: LegacyPersonalLibrary): List<ReaderPreferences> {
    val readerPreferences = mutableListOf<ReaderPreferences>()
    val siteReaderKeys = (personal.readerModes.keys + personal.readingBehaviors.keys).distinct()
    for (siteKey in siteReaderKeys) {
        val sid = SiteId.of(siteKey)
        val modeRaw = personal.readerModes[siteKey]
        val mode = if (modeRaw.isNullOrBlank()) ReaderMode.STRIP else legacyReaderMode(modeRaw)
        val behavior = personal.readingBehaviors[siteKey]
        readerPreferences += ReaderPreferences(
            siteId = sid,
            mediaId = null,
            mode = mode,
            preferOriginalImages = behavior?.originalImages ?: false,
            volumeKeyPaging = behavior?.volumeKeys ?: false,
            reverseVolumeKeys = behavior?.reverseVolume ?: false,
            keepScreenOn = behavior?.keepAwake ?: true,
            brightnessPercent = behavior?.brightnessPercent ?: -1,
        )
    }
    for ((entryKey, prefs) in personal.readerPreferences) {
        if (!entryKey.contains(':')) {
            throw BackupValidationException("旧版单本阅读偏好键格式无效：$entryKey")
        }
        val sitePart = entryKey.substringBefore(':')
        val mediaPart = entryKey.substringAfter(':').removePrefix("gallery:")
        val mode = if (prefs.mode.isBlank()) ReaderMode.STRIP else legacyReaderMode(prefs.mode)
        readerPreferences += ReaderPreferences(
            siteId = SiteId.of(sitePart),
            mediaId = mediaPart,
            mode = mode,
            fit = legacyReaderFit(prefs.fit),
            startPosition = legacyReaderStart(prefs.start),
            cropPercent = prefs.cropPercent,
            combineCover = prefs.doubleCover,
        )
    }
    return readerPreferences
}
