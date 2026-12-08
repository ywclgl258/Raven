package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Backward-compatible facade for ASMR Online pure parsers, metadata formatters, directory mappers
 * and the share-link resolver. Implementations live in [Asmr100WorkParsers], [Asmr100WorkMetadata],
 * [Asmr100DirectoryParsers], [Asmr100LinkResolver] and [Asmr100Json].
 */
internal object Asmr100Parsers {

    const val EXTRA_API_ID: String = Asmr100WorkParsers.EXTRA_API_ID
    const val EXTRA_HAS_SUBTITLE: String = Asmr100WorkParsers.EXTRA_HAS_SUBTITLE
    const val EXTRA_AGE_RATING: String = Asmr100WorkParsers.EXTRA_AGE_RATING
    const val EXTRA_CIRCLE_ID: String = Asmr100WorkParsers.EXTRA_CIRCLE_ID
    const val EXTRA_VAS: String = Asmr100WorkParsers.EXTRA_VAS
    const val EXTRA_SUBTITLE_COUNT: String = Asmr100WorkParsers.EXTRA_SUBTITLE_COUNT
    const val EXTRA_SCRIPT_COUNT: String = Asmr100WorkParsers.EXTRA_SCRIPT_COUNT
    const val EXTRA_IMAGE_COUNT: String = Asmr100WorkParsers.EXTRA_IMAGE_COUNT

    // ---- work item & metadata parsing ----

    fun workItemFromJson(
        node: JsonObject,
        preferMainCover: Boolean = false,
    ): MediaItem? = Asmr100WorkParsers.workItemFromJson(node, preferMainCover)

    fun parseWorkTags(
        rawTags: JsonArray?,
        includeI18nAliases: Boolean = true,
    ): List<TagRef> = Asmr100WorkParsers.parseWorkTags(rawTags, includeI18nAliases)

    fun voiceActorsFrom(workJson: JsonObject): List<com.raven.app.core.model.AuthorRef> =
        Asmr100WorkParsers.voiceActorsFrom(workJson)

    fun buildWorkCategories(workJson: JsonObject): List<TagRef> =
        Asmr100WorkMetadata.buildWorkCategories(workJson)

    fun parseRelatedEditions(workJson: JsonObject, currentWorkId: String): List<MediaItem> =
        Asmr100WorkParsers.parseRelatedEditions(workJson, currentWorkId)

    fun buildWorkDescription(
        workJson: JsonObject,
        workId: String,
        trackSummary: Asmr100TrackSummary,
    ): String = Asmr100WorkMetadata.buildWorkDescription(workJson, workId, trackSummary)

    // ---- track tree & subtitle parsing ----

    fun parseTrackTree(rootNodes: List<JsonObject>): Asmr100TrackSummary =
        Asmr100TrackParser.parseTrackTree(rootNodes)

    fun flattenAudioTracks(rootNodes: List<JsonObject>): List<VideoStream> =
        Asmr100TrackParser.parseTrackTree(rootNodes).streams

    // ---- directory parsers ----

    fun parseTagsDirectory(array: JsonArray): List<DirectoryEntry> =
        Asmr100DirectoryParsers.parseTagsDirectory(array)

    fun parseVasDirectory(array: JsonArray): List<DirectoryEntry> =
        Asmr100DirectoryParsers.parseVasDirectory(array)

    fun parseCirclesDirectory(array: JsonArray): List<DirectoryEntry> =
        Asmr100DirectoryParsers.parseCirclesDirectory(array)

    // ---- local defense-in-depth filtering ----

    fun applyLocalFilters(
        items: List<MediaItem>,
        filters: AdvancedSearchFilters,
    ): List<MediaItem> = Asmr100WorkParsers.applyLocalFilters(items, filters)

    // ---- link resolution & work ID extraction ----

    fun extractWorkId(raw: String): String? =
        Asmr100LinkResolver.extractWorkId(raw)

    fun resolveShareLink(url: String): ResolvedLink? =
        Asmr100LinkResolver.resolveShareLink(url)

    // ---- misc formatters & helpers ----

    fun audioMimeHint(extension: String): String? = Asmr100TrackParser.audioMimeHint(extension)

    fun formatClockDuration(seconds: Int): String = Asmr100TrackParser.formatClockDuration(seconds)

    fun formatChineseDuration(seconds: Int): String = Asmr100WorkMetadata.formatChineseDuration(seconds)

    fun looksLikeJson(text: String): Boolean = Asmr100Json.looksLikeJson(text)

    fun parseQuery(rawQuery: String): Map<String, String> = Asmr100LinkResolver.parseQuery(rawQuery)
}
