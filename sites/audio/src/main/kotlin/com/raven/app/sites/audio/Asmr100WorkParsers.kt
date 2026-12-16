package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBoolOrNull
import com.raven.app.core.sitespi.safeDouble
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.stringOrNull
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Work item mapping, tag/VA parsing and local defense-in-depth filtering for ASMR Online. */
internal object Asmr100WorkParsers {

    const val EXTRA_API_ID: String = "apiId"
    const val EXTRA_HAS_SUBTITLE: String = "hasSubtitle"
    const val EXTRA_AGE_RATING: String = "ageRating"
    const val EXTRA_CIRCLE_ID: String = "circleId"
    const val EXTRA_VAS: String = "vas"
    const val EXTRA_SUBTITLE_COUNT: String = "subtitleCount"
    const val EXTRA_SCRIPT_COUNT: String = "scriptCount"
    const val EXTRA_IMAGE_COUNT: String = "imageCount"
    internal val workPathRegex = Regex("/work/([RBV]J\\d+)/?", RegexOption.IGNORE_CASE)
    internal val workIdOnlyRegex = Regex("^[RBV]J\\d+$", RegexOption.IGNORE_CASE)

    // ---- work item & metadata parsing ----

    fun workItemFromJson(
        node: JsonObject,
        preferMainCover: Boolean = false,
    ): MediaItem? {
        val numericId = node.safeInt("id") ?: return null
        val title = node.stringOrNull("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
        if (title.isBlank()) return null
        val workId = normalizeWorkId(node.stringOrNull("source_id"), numericId)
        val circleObj = node.safeObject("circle")
        val circleName = (circleObj?.stringOrNull("name") ?: node.stringOrNull("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            .orEmpty()
        val circleId = circleObj?.safeInt("id") ?: node.safeInt("circle_id")
        val cover = if (preferMainCover) {
            node.stringOrNull("mainCoverUrl")
                ?: node.stringOrNull("thumbnailCoverUrl")
                ?: defaultCoverUrl(numericId, "main")
        } else {
            node.stringOrNull("thumbnailCoverUrl")
                ?: node.stringOrNull("mainCoverUrl")
                ?: defaultCoverUrl(numericId, "240x240")
        }
        val release = node.stringOrNull("release").orEmpty()
        val rate = node.safeDouble("rate_average_2dp")?.toFloat()?.takeIf { it > 0f && it <= 5f }
        val dlCount = node.safeLong("dl_count")
        val reviewCount = node.safeLong("review_count")?.takeIf { it > 0L }
        val duration = node.safeLong("duration")?.toInt()?.takeIf { it > 0 }
        val hasSubtitle = node.safeBoolOrNull("has_subtitle") == true
        val ageRating = node.stringOrNull("age_category_string")?.lowercase(Locale.ROOT)
            ?: if (node.safeBoolOrNull("nsfw") == false) "general" else null
        val languageLabel = Asmr100WorkMetadata.resolveLanguageLabel(node)
        val vas = voiceActorsFrom(node)
        val tags = parseWorkTags(node.safeArray("tags"), includeI18nAliases = true)

        val extra = buildMap<String, String> {
            put(EXTRA_API_ID, numericId.toString())
            if (hasSubtitle) {
                put(EXTRA_HAS_SUBTITLE, "true")
                put("filter.字幕", "带字幕")
            }
            rate?.let { put("filter.评分", if (it >= 4.5f) "4.5 分及以上" else "低于 4.5 分") }
            if (vas.isNotEmpty()) put("filter.声优", if (vas.size == 1) "单人" else "多人")
            if (!ageRating.isNullOrBlank()) put(EXTRA_AGE_RATING, ageRating)
            if (circleId != null && circleId > 0) put(EXTRA_CIRCLE_ID, circleId.toString())
            if (vas.isNotEmpty()) put(EXTRA_VAS, vas.joinToString(" / ") { it.name })
        }

        return MediaItem(
            siteId = Asmr100QueryBuilder.SITE_ID,
            id = workId,
            url = "${Asmr100QueryBuilder.BASE_URL}/work/$workId",
            kind = MediaKind.AUDIO,
            title = title,
            coverUrl = cover,
            durationSeconds = duration,
            views = dlCount,
            likes = reviewCount,
            rating = rate,
            dateLabel = release.takeIf { it.isNotBlank() },
            author = circleName.takeIf { it.isNotBlank() }?.let {
                AuthorRef(
                    id = it,
                    name = it,
                    role = "社团",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$circle:$it\$"),
                )
            },
            tags = tags,
            language = languageLabel,
            extra = extra,
        )
    }

    fun parseWorkTags(
        rawTags: JsonArray?,
        includeI18nAliases: Boolean = true,
    ): List<TagRef> {
        if (rawTags == null || rawTags.isEmpty()) return emptyList()
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        for (tagNode in rawTags) {
            val tagObj = tagNode as? JsonObject ?: continue
            val rawName = tagObj.stringOrNull("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
            val i18n = tagObj.safeObject("i18n")
            val zhCn = i18n?.i18nName("zh-cn")
            val zhTw = i18n?.i18nName("zh-tw")
            val enUs = i18n?.i18nName("en-us")
            val jaJp = i18n?.i18nName("ja-jp")

            val primarySlug = rawName ?: zhCn ?: zhTw ?: enUs ?: jaJp ?: continue
            val primaryLabel = chooseDisplayLabel(
                rawName = rawName,
                zhCn = zhCn,
                zhTw = zhTw,
                jaJp = jaJp,
                enUs = enUs,
            ) ?: primarySlug
            val count = tagObj.safeInt("count")?.takeIf { it >= 0 }
            val tagUrl = Asmr100QueryBuilder.directoryWorkUrl("\$tag:$primarySlug\$")

            if (seen.add(primarySlug.lowercase(Locale.ROOT))) {
                result.add(
                    TagRef(
                        slug = primarySlug,
                        label = primaryLabel,
                        namespace = "tag",
                        url = tagUrl,
                        count = count,
                    ),
                )
            }
            if (includeI18nAliases) {
                for (alt in listOfNotNull(zhCn, zhTw, enUs, jaJp)) {
                    val key = alt.lowercase(Locale.ROOT)
                    if (key == primarySlug.lowercase(Locale.ROOT) || key == primaryLabel.lowercase(Locale.ROOT)) {
                        continue
                    }
                    if (seen.add(key)) {
                        result.add(TagRef(slug = alt, label = alt, namespace = "tag", url = tagUrl))
                    }
                }
            }
        }
        return result
    }

    /**
     * Picks the best Chinese-friendly display label for a tag.
     * On ASMR Online, some entries have `i18n.zh-cn.name` overwritten to the Japanese name while
     * top-level `name` holds the Chinese translation; conversely, Japanese-keyed entries have the
     * Chinese label in `i18n.zh-cn.name`. Prefer `zh-cn`/`zh-tw` when distinct from `ja-jp`,
     * otherwise fall back to `rawName`.
     */
    internal fun chooseDisplayLabel(
        rawName: String?,
        zhCn: String?,
        zhTw: String?,
        jaJp: String?,
        enUs: String?,
    ): String? {
        if (zhCn != null && !zhCn.equals(jaJp, ignoreCase = true)) return zhCn
        if (zhTw != null && !zhTw.equals(jaJp, ignoreCase = true)) return zhTw
        if (rawName != null) return rawName
        return zhCn ?: zhTw ?: enUs ?: jaJp
    }

    fun voiceActorsFrom(workJson: JsonObject): List<AuthorRef> =
        (workJson.safeArray("vas") ?: emptyList()).mapNotNull { vaNode ->
            val name = (vaNode as? JsonObject)?.stringOrNull("name")
                ?.let(HtmlUrlCleaner::cleanText)
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            AuthorRef(
                id = name,
                name = name,
                role = "CV",
                url = Asmr100QueryBuilder.directoryWorkUrl("\$va:$name\$"),
            )
        }.distinctBy { it.id.lowercase(Locale.ROOT) }

    fun parseRelatedEditions(workJson: JsonObject, currentWorkId: String): List<MediaItem> {
        val editions = workJson.safeArray("other_language_editions_in_db") ?: return emptyList()
        val circleName = (workJson.safeObject("circle")?.stringOrNull("name") ?: workJson.stringOrNull("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            .orEmpty()
        return editions.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val numericId = obj.safeInt("id") ?: return@mapNotNull null
            val workId = normalizeWorkId(obj.stringOrNull("source_id"), numericId)
            if (workId.equals(currentWorkId, ignoreCase = true)) return@mapNotNull null
            val rawTitle = obj.stringOrNull("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
            if (rawTitle.isBlank()) return@mapNotNull null
            val lang = obj.stringOrNull("lang")?.let(HtmlUrlCleaner::cleanText).orEmpty()
            val displayTitle = if (lang.isNotBlank() && !rawTitle.contains(lang)) {
                "[$lang] $rawTitle"
            } else {
                rawTitle
            }
            MediaItem(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = workId,
                url = "${Asmr100QueryBuilder.BASE_URL}/work/$workId",
                kind = MediaKind.AUDIO,
                title = displayTitle,
                coverUrl = defaultCoverUrl(numericId, "240x240"),
                author = circleName.takeIf { it.isNotBlank() }?.let { AuthorRef(id = it, name = it, role = "社团") },
                language = lang.takeIf { it.isNotBlank() },
                extra = mapOf(EXTRA_API_ID to numericId.toString()),
            )
        }.distinctBy { it.id }
    }

    // ---- local defense-in-depth filtering ----

    fun applyLocalFilters(
        items: List<MediaItem>,
        filters: AdvancedSearchFilters,
    ): List<MediaItem> {
        val minDurSec = filters.minDurationMinutes?.takeIf { it > 0 }?.times(60)
        val maxDurSec = filters.maxDurationMinutes?.takeIf { it > 0 }?.times(60)
        val minRating = filters.minRating?.takeIf { it in 1..5 }?.toFloat()
        if (minDurSec == null && maxDurSec == null && minRating == null) {
            return items
        }
        return items.filter { item ->
            val dur = item.durationSeconds
            if (minDurSec != null && dur != null && dur < minDurSec) return@filter false
            if (maxDurSec != null && dur != null && dur > maxDurSec) return@filter false
            val rate = item.rating
            if (minRating != null && rate != null && rate < minRating) return@filter false
            true
        }
    }

    private fun normalizeWorkId(sourceId: String?, numericId: Int): String {
        val trimmed = sourceId?.trim().orEmpty()
        if (trimmed.isBlank()) return "RJ$numericId"
        return if (workIdOnlyRegex.containsMatchIn(trimmed)) {
            trimmed.uppercase(Locale.ROOT)
        } else {
            trimmed
        }
    }

    private fun defaultCoverUrl(numericId: Int, type: String): String =
        "${Asmr100QueryBuilder.API_BASE}/api/cover/$numericId.jpg?type=$type"
}
