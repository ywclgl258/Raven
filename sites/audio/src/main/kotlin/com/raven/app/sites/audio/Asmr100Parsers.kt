package com.raven.app.sites.audio

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * Pure JSON parsers, metadata formatters, directory mappers, and share-link resolver for ASMR Online.
 */
internal object Asmr100Parsers {

    const val EXTRA_API_ID: String = "apiId"
    const val EXTRA_HAS_SUBTITLE: String = "hasSubtitle"
    const val EXTRA_AGE_RATING: String = "ageRating"
    const val EXTRA_CIRCLE_ID: String = "circleId"
    const val EXTRA_VAS: String = "vas"
    const val EXTRA_SUBTITLE_COUNT: String = "subtitleCount"
    const val EXTRA_SCRIPT_COUNT: String = "scriptCount"
    const val EXTRA_IMAGE_COUNT: String = "imageCount"

    private val workPathRegex = Regex("/work/([RBV]J\\d+)/?", RegexOption.IGNORE_CASE)
    private val workIdOnlyRegex = Regex("^[RBV]J\\d+$", RegexOption.IGNORE_CASE)
    private val dslTagRegex = Regex("^\\\$tag:(.+)\\\$$", RegexOption.IGNORE_CASE)
    private val dslVaRegex = Regex("^\\\$va:(.+)\\\$$", RegexOption.IGNORE_CASE)
    private val dslCircleRegex = Regex("^\\\$circle:(.+)\\\$$", RegexOption.IGNORE_CASE)

    // ---- work item & metadata parsing ----

    fun workItemFromJson(
        node: JsonObject,
        preferMainCover: Boolean = false,
    ): MediaItem? {
        val numericId = node.intField("id") ?: return null
        val title = node.stringField("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
        if (title.isBlank()) return null
        val workId = normalizeWorkId(node.stringField("source_id"), numericId)
        val circleObj = node.jsonObjectField("circle")
        val circleName = (circleObj?.stringField("name") ?: node.stringField("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            .orEmpty()
        val circleId = circleObj?.intField("id") ?: node.intField("circle_id")
        val cover = if (preferMainCover) {
            node.stringField("mainCoverUrl")
                ?: node.stringField("thumbnailCoverUrl")
                ?: defaultCoverUrl(numericId, "main")
        } else {
            node.stringField("thumbnailCoverUrl")
                ?: node.stringField("mainCoverUrl")
                ?: defaultCoverUrl(numericId, "240x240")
        }
        val release = node.stringField("release").orEmpty()
        val rate = node.doubleField("rate_average_2dp")?.toFloat()?.takeIf { it > 0f && it <= 5f }
        val dlCount = node.longField("dl_count")
        val reviewCount = node.longField("review_count")?.takeIf { it > 0L }
        val duration = node.longField("duration")?.toInt()?.takeIf { it > 0 }
        val hasSubtitle = node.booleanField("has_subtitle") == true
        val ageRating = node.stringField("age_category_string")?.lowercase(Locale.ROOT)
            ?: if (node.booleanField("nsfw") == false) "general" else null
        val languageLabel = resolveLanguageLabel(node)
        val vas = voiceActorsFrom(node)
        val tags = parseWorkTags(node.arrayField("tags"), includeI18nAliases = true)

        val extra = buildMap<String, String> {
            put(EXTRA_API_ID, numericId.toString())
            if (hasSubtitle) put(EXTRA_HAS_SUBTITLE, "true")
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
            val rawName = tagObj.stringField("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
            val i18n = tagObj.jsonObjectField("i18n")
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
            val count = tagObj.intField("count")?.takeIf { it >= 0 }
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
    private fun chooseDisplayLabel(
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
        (workJson.arrayField("vas") ?: emptyList()).mapNotNull { vaNode ->
            val name = (vaNode as? JsonObject)?.stringField("name")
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

    fun buildWorkCategories(workJson: JsonObject): List<TagRef> = buildList {
        val age = workJson.stringField("age_category_string")?.lowercase(Locale.ROOT)
        when (age) {
            "general" -> add(
                TagRef(
                    slug = "\$age:general\$",
                    label = "全年龄",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:general\$"),
                ),
            )
            "r15" -> add(
                TagRef(
                    slug = "\$age:r15\$",
                    label = "R15",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:r15\$"),
                ),
            )
            "adult" -> add(
                TagRef(
                    slug = "\$age:adult\$",
                    label = "R18",
                    namespace = "age",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$age:adult\$"),
                ),
            )
        }
        if (workJson.booleanField("has_subtitle") == true) {
            add(
                TagRef(
                    slug = Asmr100QueryBuilder.SECTION_SUBTITLED,
                    label = "带字幕",
                    namespace = "feature",
                    url = "${Asmr100QueryBuilder.BASE_URL}/works?subtitle=1",
                ),
            )
        }
        resolveLanguageCode(workJson)?.let { langCode ->
            val label = languageLabelForCode(langCode) ?: return@let
            add(
                TagRef(
                    slug = "\$lang:$langCode\$",
                    label = label,
                    namespace = "language",
                    url = Asmr100QueryBuilder.directoryWorkUrl("\$lang:$langCode\$"),
                ),
            )
        }
    }

    fun parseRelatedEditions(workJson: JsonObject, currentWorkId: String): List<MediaItem> {
        val editions = workJson.arrayField("other_language_editions_in_db") ?: return emptyList()
        val circleName = (workJson.jsonObjectField("circle")?.stringField("name") ?: workJson.stringField("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            .orEmpty()
        return editions.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val numericId = obj.intField("id") ?: return@mapNotNull null
            val workId = normalizeWorkId(obj.stringField("source_id"), numericId)
            if (workId.equals(currentWorkId, ignoreCase = true)) return@mapNotNull null
            val rawTitle = obj.stringField("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
            if (rawTitle.isBlank()) return@mapNotNull null
            val lang = obj.stringField("lang")?.let(HtmlUrlCleaner::cleanText).orEmpty()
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

    fun buildWorkDescription(
        workJson: JsonObject,
        workId: String,
        trackSummary: Asmr100TrackSummary,
    ): String {
        val lines = ArrayList<String>()

        val badges = buildList {
            add("作品号：$workId")
            when (workJson.stringField("age_category_string")?.lowercase(Locale.ROOT)) {
                "general" -> add("全年龄")
                "r15" -> add("R15")
                "adult" -> add("R18")
            }
            resolveLanguageLabel(workJson)?.let { add(it) }
            if (workJson.booleanField("has_subtitle") == true || trackSummary.subtitleCount > 0) {
                add("含字幕")
            }
        }
        lines.add(badges.joinToString(" · "))

        val circleName = (workJson.jsonObjectField("circle")?.stringField("name") ?: workJson.stringField("name"))
            ?.let(HtmlUrlCleaner::cleanText)
            ?.takeIf { it.isNotBlank() }
        val vas = voiceActorsFrom(workJson).map { it.name }
        val creatorParts = buildList {
            circleName?.let { add("社团：$it") }
            if (vas.isNotEmpty()) add("声优：${vas.joinToString(" / ")}")
        }
        if (creatorParts.isNotEmpty()) {
            lines.add(creatorParts.joinToString(" · "))
        }

        val release = workJson.stringField("release")?.takeIf { it.isNotBlank() }
        val createDate = workJson.stringField("create_date")?.takeIf { it.isNotBlank() && it != release }
        val durationSec = workJson.longField("duration")?.toInt()?.takeIf { it > 0 }
            ?: trackSummary.totalDurationSeconds.takeIf { it > 0 }
        val timeParts = buildList {
            release?.let { add("发售：$it") }
            createDate?.let { add("收录：$it") }
            durationSec?.let { add("时长：${formatChineseDuration(it)}") }
        }
        if (timeParts.isNotEmpty()) {
            lines.add(timeParts.joinToString(" · "))
        }

        buildDescriptionStatLine(workJson)?.let(lines::add)
        buildDescriptionAssetLine(trackSummary)?.let(lines::add)
        buildDescriptionEditionLine(workJson)?.let(lines::add)

        return lines.joinToString("\n")
    }

    // ---- track tree & subtitle parsing ----

    fun parseTrackTree(rootNodes: List<JsonObject>): Asmr100TrackSummary =
        Asmr100TrackParser.parseTrackTree(rootNodes)

    fun flattenAudioTracks(rootNodes: List<JsonObject>): List<VideoStream> =
        Asmr100TrackParser.parseTrackTree(rootNodes).streams

    // ---- directory parsers ----

    fun parseTagsDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val rawName = obj.stringField("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
            val i18n = obj.jsonObjectField("i18n")
            val zhCn = i18n?.i18nName("zh-cn")
            val zhTw = i18n?.i18nName("zh-tw")
            val jaJp = i18n?.i18nName("ja-jp")
            val enUs = i18n?.i18nName("en-us")
            val primarySlug = rawName ?: zhCn ?: zhTw ?: jaJp ?: enUs ?: return@mapNotNull null
            val title = chooseDisplayLabel(rawName, zhCn, zhTw, jaJp, enUs) ?: primarySlug
            val count = obj.intField("count")?.takeIf { it >= 0 }
            val subtitle = listOfNotNull(jaJp, enUs, rawName)
                .distinctBy { it.lowercase(Locale.ROOT) }
                .filterNot { it.equals(title, ignoreCase = true) }
                .take(2)
                .joinToString(" / ")
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = primarySlug,
                title = title,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$tag:$primarySlug\$"),
                kind = SearchScope.TAG,
                subtitle = subtitle,
                itemCount = count,
            )
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

    fun parseVasDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val name = obj.stringField("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val count = obj.intField("count")?.takeIf { it >= 0 }
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = "${Asmr100QueryBuilder.VA_PREFIX}$name",
                title = name,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$va:$name\$"),
                kind = SearchScope.AUTHOR,
                subtitle = "声优 / CV",
                itemCount = count,
            )
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

    fun parseCirclesDirectory(array: JsonArray): List<DirectoryEntry> =
        array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val name = obj.stringField("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val count = obj.intField("count")?.takeIf { it >= 0 }
            DirectoryEntry(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = "${Asmr100QueryBuilder.CIRCLE_PREFIX}$name",
                title = name,
                url = Asmr100QueryBuilder.directoryWorkUrl("\$circle:$name\$"),
                kind = SearchScope.AUTHOR,
                subtitle = "社团",
                itemCount = count,
            )
        }.sortedWith(
            compareByDescending<DirectoryEntry> { it.itemCount ?: 0 }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

    // ---- local defense-in-depth filtering ----

    fun applyLocalFilters(
        items: List<MediaItem>,
        filters: AdvancedSearchFilters,
    ): List<MediaItem> {
        val excludes = filters.excludeTags
        val minDurSec = filters.minDurationMinutes?.takeIf { it > 0 }?.times(60)
        val maxDurSec = filters.maxDurationMinutes?.takeIf { it > 0 }?.times(60)
        val minRating = filters.minRating?.takeIf { it in 1..5 }?.toFloat()
        if (excludes.isEmpty() && minDurSec == null && maxDurSec == null && minRating == null) {
            return items
        }
        return items.filter { item ->
            if (excludes.isNotEmpty() && !ContentFilter.isAllowed(item, excludes)) return@filter false
            val dur = item.durationSeconds
            if (minDurSec != null && dur != null && dur < minDurSec) return@filter false
            if (maxDurSec != null && dur != null && dur > maxDurSec) return@filter false
            val rate = item.rating
            if (minRating != null && rate != null && rate < minRating) return@filter false
            true
        }
    }

    // ---- link resolution & work ID extraction ----

    fun extractWorkId(raw: String): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${Asmr100QueryBuilder.BASE_URL.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!Asmr100QueryBuilder.DESCRIPTOR.matchesHost(host)) return null
        val path = uri.rawPath.orEmpty()
        workPathRegex.find(path)?.let { return it.groupValues[1].uppercase(Locale.ROOT) }
        val last = path.trimEnd('/').substringAfterLast('/')
        if (workIdOnlyRegex.containsMatchIn(last)) return last.uppercase(Locale.ROOT)
        return null
    }

    fun resolveShareLink(url: String): ResolvedLink? {
        val host = UrlSanitizer.extractHost(url) ?: return null
        if (!Asmr100QueryBuilder.DESCRIPTOR.matchesHost(host)) return null
        extractWorkId(url)?.let { workId ->
            return ResolvedLink.Audio(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = workId,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/work/$workId",
            )
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val path = uri.rawPath.orEmpty().trimEnd('/').lowercase(Locale.ROOT)
        when {
            path == "/tags" || path.endsWith("/tags") -> return ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_TAGS,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/tags",
            )
            path == "/vas" || path.endsWith("/vas") -> return ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_VAS,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/vas",
            )
            path == "/circles" || path.endsWith("/circles") -> return ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_CIRCLES,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/circles",
            )
            path == "/popular" || path.endsWith("/popular") ||
                path == "/recommend" || path.endsWith("/recommend") -> {
                val targetSection = if (path == "/recommend" || path.endsWith("/recommend")) {
                    Asmr100QueryBuilder.SECTION_RECOMMEND
                } else {
                    Asmr100QueryBuilder.SECTION_RECOMMENDER
                }
                val params = parseQuery(uri.rawQuery.orEmpty())
                val keyword = params["keyword"]?.trim()?.takeIf { it.isNotEmpty() }
                val subtitle = params["subtitle"] == "1" || params["subtitle"].equals("true", ignoreCase = true)
                val page = params["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val (resolvedQuery, resolvedScope) = parseKeywordScope(keyword)
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = Asmr100QueryBuilder.SITE_ID,
                        section = targetSection,
                        category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                        sort = FeedSort.TRENDING,
                        page = page,
                        query = resolvedQuery,
                        scope = resolvedScope,
                    ),
                )
            }
            path == "/works" || path.endsWith("/works") || path.isEmpty() -> {
                val params = parseQuery(uri.rawQuery.orEmpty())
                val keyword = params["keyword"]?.trim()?.takeIf { it.isNotEmpty() }
                val subtitle = params["subtitle"] == "1" || params["subtitle"].equals("true", ignoreCase = true)
                val sort = mapOrderParamToSort(params["order"], params["sort"])
                val page = params["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                if (keyword != null) {
                    dslTagRegex.matchEntire(keyword)?.let { match ->
                        return ResolvedLink.Feed(
                            FeedRequest(
                                siteId = Asmr100QueryBuilder.SITE_ID,
                                query = match.groupValues[1],
                                scope = SearchScope.TAG,
                                category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                    dslVaRegex.matchEntire(keyword)?.let { match ->
                        return ResolvedLink.Feed(
                            FeedRequest(
                                siteId = Asmr100QueryBuilder.SITE_ID,
                                query = "${Asmr100QueryBuilder.VA_PREFIX}${match.groupValues[1]}",
                                scope = SearchScope.AUTHOR,
                                category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                    dslCircleRegex.matchEntire(keyword)?.let { match ->
                        return ResolvedLink.Feed(
                            FeedRequest(
                                siteId = Asmr100QueryBuilder.SITE_ID,
                                query = "${Asmr100QueryBuilder.CIRCLE_PREFIX}${match.groupValues[1]}",
                                scope = SearchScope.AUTHOR,
                                category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                }
                if (path == "/works" || path.endsWith("/works") || keyword != null || subtitle) {
                    return ResolvedLink.Feed(
                        FeedRequest(
                            siteId = Asmr100QueryBuilder.SITE_ID,
                            query = keyword,
                            section = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else Asmr100QueryBuilder.SECTION_LATEST,
                            category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                            sort = sort,
                            page = page,
                        ),
                    )
                }
            }
        }
        return null
    }

    // ---- misc formatters & helpers ----

    fun audioMimeHint(extension: String): String? = Asmr100TrackParser.audioMimeHint(extension)

    fun formatClockDuration(seconds: Int): String = Asmr100TrackParser.formatClockDuration(seconds)

    fun formatChineseDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return buildString {
            if (hours > 0) append("${hours} 小时 ")
            if (mins > 0 || hours > 0) append("${mins} 分 ")
            append("${secs} 秒")
        }.trim()
    }

    fun looksLikeJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }

    fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        rawQuery.split('&').forEach { part ->
            if (part.isEmpty()) return@forEach
            val eq = part.indexOf('=')
            val key = HtmlUrlCleaner.decodeUrlComponent(if (eq >= 0) part.substring(0, eq) else part)
            val value = if (eq >= 0) HtmlUrlCleaner.decodeUrlComponent(part.substring(eq + 1)) else ""
            if (key.isNotEmpty()) result[key] = value
        }
        return result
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

    private fun resolveLanguageCode(node: JsonObject): String? {
        val transLang = node.jsonObjectField("translation_info")?.stringField("lang")
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
        if (transLang != null) return transLang
        val attrs = node.stringField("work_attributes").orEmpty()
        return when {
            attrs.contains("CHI_HANS") -> "CHI_HANS"
            attrs.contains("CHI_HANT") -> "CHI_HANT"
            attrs.contains("ENG") -> "ENG"
            attrs.contains("JPN") -> "JPN"
            else -> null
        }
    }

    private fun resolveLanguageLabel(node: JsonObject): String? =
        resolveLanguageCode(node)?.let(::languageLabelForCode)

    private fun languageLabelForCode(code: String): String? = when (code.uppercase(Locale.ROOT)) {
        "CHI_HANS" -> "简体中文"
        "CHI_HANT" -> "繁体中文"
        "CHI" -> "中文"
        "JPN" -> "日本語"
        "ENG" -> "English"
        "KO_KR", "KOR" -> "한국어"
        else -> null
    }

    private fun parseKeywordScope(keyword: String?): Pair<String?, SearchScope> {
        if (keyword == null) return null to SearchScope.ALL
        dslTagRegex.matchEntire(keyword)?.let { match ->
            return match.groupValues[1] to SearchScope.TAG
        }
        dslVaRegex.matchEntire(keyword)?.let { match ->
            return "${Asmr100QueryBuilder.VA_PREFIX}${match.groupValues[1]}" to SearchScope.AUTHOR
        }
        dslCircleRegex.matchEntire(keyword)?.let { match ->
            return "${Asmr100QueryBuilder.CIRCLE_PREFIX}${match.groupValues[1]}" to SearchScope.AUTHOR
        }
        return keyword to SearchScope.ALL
    }

    private fun mapOrderParamToSort(order: String?, sort: String?): FeedSort = when (order?.lowercase(Locale.ROOT)) {
        "dl_count" -> FeedSort.POPULAR
        "rate_average_2dp" -> FeedSort.RATING
        "rate_count" -> FeedSort.TRENDING
        "review_count" -> FeedSort.LIKES
        "duration" -> FeedSort.DURATION
        "random", "betterrandom" -> FeedSort.RANDOM
        "release" -> if (sort.equals("asc", ignoreCase = true)) FeedSort.OLDEST else FeedSort.NEWEST
        else -> FeedSort.NEWEST
    }
}

internal fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

internal fun JsonObject.intField(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.longField(name: String): Long? =
    (this[name] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.doubleField(name: String): Double? =
    (this[name] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.booleanField(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.arrayField(name: String): JsonArray? =
    this[name] as? JsonArray

internal fun JsonObject.jsonArrayField(name: String): JsonArray? =
    this[name] as? JsonArray

internal fun JsonObject.jsonObjectField(name: String): JsonObject? =
    this[name] as? JsonObject

internal fun JsonObject.i18nName(localeKey: String): String? {
    val node = this[localeKey] ?: return null
    val raw = when (node) {
        is JsonObject -> node.stringField("name")
        is JsonPrimitive -> if (node.content == "null") null else node.content
        else -> null
    }
    return raw?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
}

private fun buildDescriptionStatLine(workJson: JsonObject): String? {
    val dlCount = workJson.longField("dl_count")?.takeIf { it > 0L }
    val rate = workJson.doubleField("rate_average_2dp")?.takeIf { it > 0.0 && it <= 5.0 }
    val rateCount = workJson.intField("rate_count")?.takeIf { it > 0 }
    val reviewCount = workJson.intField("review_count")?.takeIf { it > 0 }
    val price = workJson.intField("price")?.takeIf { it > 0 }
    val statParts = buildList {
        dlCount?.let { add("销量：$it") }
        if (rate != null) {
            val formattedRate = String.format(Locale.ROOT, "%.2f", rate)
            val suffix = if (rateCount != null) " ($rateCount 评)" else ""
            add("评分：$formattedRate ★$suffix")
        }
        reviewCount?.let { add("评论：$it") }
        price?.let { add("售价：¥$it") }
    }
    return statParts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun buildDescriptionAssetLine(trackSummary: Asmr100TrackSummary): String? {
    val assetParts = buildList {
        if (trackSummary.streams.isNotEmpty()) add("${trackSummary.streams.size} 条音轨")
        if (trackSummary.subtitleCount > 0) add("${trackSummary.subtitleCount} 份字幕")
        if (trackSummary.scriptCount > 0) add("${trackSummary.scriptCount} 份台本")
        if (trackSummary.imageCount > 0) add("${trackSummary.imageCount} 张特典图")
    }
    return assetParts.takeIf { it.isNotEmpty() }?.let { "内容：${it.joinToString(" · ")}" }
}

private fun buildDescriptionEditionLine(workJson: JsonObject): String? {
    val editions = workJson.arrayField("other_language_editions_in_db")
        ?.mapNotNull { it as? JsonObject }
        ?.mapNotNull { ed ->
            val edId = ed.stringField("source_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val edLang = ed.stringField("lang")?.takeIf { it.isNotBlank() } ?: "其他版本"
            "$edLang ($edId)"
        }
        .orEmpty()
    return editions.takeIf { it.isNotEmpty() }?.let { "关联语言版本：${it.joinToString(" / ")}" }
}
