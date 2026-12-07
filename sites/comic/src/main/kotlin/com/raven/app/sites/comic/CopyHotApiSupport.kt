package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Shared protocol helpers, header builders, and JSON parsers for CopyManga (`mangacopy`)
 * and HotManga (`relamanhua`), aligned with official CopyManga 3.1.1 and Kira/Copy20 references.
 */
internal object CopyHotApiSupport {

    const val DEFAULT_COPY_APP_VERSION: String = CopyAppProtocol.DEFAULT_COPY_APP_VERSION
    const val DEFAULT_COPY_VERSION_CODE: String = CopyAppProtocol.DEFAULT_COPY_VERSION_CODE
    const val COPY_OFFICIAL_CERT_MD5: String = CopyAppProtocol.COPY_OFFICIAL_CERT_MD5
    const val HOTMANGA_WEB_VERSION: String = "2024.04.28"

    val COPY_API_HOSTS: List<String> = CopyAppProtocol.COPY_API_HOSTS

    val HOTMANGA_API_HOSTS: List<String> = listOf(
        "mapi.hotmangasg.com",
        "mapi.hotmangasd.com",
        "mapi.hotmangasf.com",
        "api.manga2026.xyz",
        "mapi.elfgjfghkk.club",
        "mapi.fgjfghkkcenter.club",
        "mapi.fgjfghkk.club",
    )

    val COPY_UM_STRING: String = CopyAppProtocol.COPY_UM_STRING

    val COVER_SIZE_REGEX = CopyAppProtocol.COVER_SIZE_REGEX

    val THEMES: List<Pair<String, String>> = listOf(
        "aiqing" to "爱情",
        "huanlexiang" to "欢乐向",
        "maoxian" to "冒险",
        "qihuan" to "奇幻",
        "baihe" to "百合",
        "xiaoyuan" to "校园",
        "kehuan" to "科幻",
        "dongfang" to "东方",
        "danmei" to "耽美",
        "gedou" to "格斗",
        "teenslove" to "TL",
        "shenghuo" to "生活",
        "qingxiaoshuo" to "轻小说",
        "qita" to "其他",
        "xuanyi" to "悬疑",
        "mengxi" to "萌系",
        "shengui" to "神鬼",
        "zhichang" to "职场",
        "zhiyu" to "治愈",
        "jiecao" to "节操",
    )

    val CATALOG_SECTIONS: List<SiteSectionSpec> = buildCopyHotCatalogSections(THEMES)

    data class ComicMetadata(
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val description: String,
        val statusLabel: String?,
        val popular: Long?,
        val updatedAt: String?,
        val comicUuid: String? = null,
        val regionLabel: String? = null,
        val lastChapterName: String? = null,
        val categories: List<TagRef> = emptyList(),
    )

    data class ChapterEntry(
        val uuid: String,
        val name: String,
        val groupPathWord: String = "default",
        val groupName: String = "",
        val datetimeCreated: String? = null,
    ) {
        val displayTitle: String
            get() = if (groupPathWord == "default" || groupName.isBlank()) {
                name
            } else {
                "[$groupName] $name"
            }
    }

    private val ASCII_SLUG_REGEX = Regex("""^[a-z0-9_-]{2,40}$""")

    fun resolveThemeSlug(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("theme_")?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        THEMES.firstOrNull { it.first.equals(cleaned, ignoreCase = true) || it.second.equals(cleaned, ignoreCase = true) }
            ?.let { return it.first }
        val lower = cleaned.lowercase(Locale.ROOT)
        return if (ASCII_SLUG_REGEX.matches(lower)) lower else null
    }

    fun parseComments(results: JsonObject): List<CommentItem> =
        results.safeArray("list").orEmpty().mapIndexedNotNull { idx, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val body = HtmlUrlCleaner.cleanText(obj.safeString("comment").ifBlank { obj.safeString("content") })
            if (body.isBlank()) return@mapIndexedNotNull null
            val author = HtmlUrlCleaner.cleanText(
                obj.safeString("user_name").ifBlank { obj.safeString("nickname") },
            ).ifBlank { "匿名" }
            val avatar = obj.safeString("user_avatar")
            val time = obj.safeString("create_at").ifBlank { obj.safeString("datetime_created") }
            val id = obj.safeString("id").ifBlank { obj.safeInt("id")?.toString().orEmpty() }
                .ifBlank { "c-${idx + 1}" }
            CommentItem(
                id = id,
                author = author,
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
            )
        }

    fun md5Hex(input: String): String = CopyAppProtocol.md5Hex(input)

    fun hmacSha256Hex(key: String, message: String): String = CopyAppProtocol.hmacSha256Hex(key, message)

    fun utc8Date(epochMillis: Long): String = CopyAppProtocol.utc8Date(epochMillis)

    fun stableDeviceIdentity(sessionStore: SiteSessionStore?, siteId: SiteId): Pair<String, String> =
        CopyAppProtocol.stableDeviceIdentity(sessionStore, siteId)

    fun buildCopyAppHeaders(
        version: String = DEFAULT_COPY_APP_VERSION,
        versionCode: String = DEFAULT_COPY_VERSION_CODE,
        device: String,
        pseudoId: String,
        token: String? = null,
        epochMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> = CopyAppProtocol.buildCopyAppHeaders(
        version = version,
        versionCode = versionCode,
        device = device,
        pseudoId = pseudoId,
        token = token,
        epochMillis = epochMillis,
    )

    fun isPinnedApiHost(host: String, pinnedHosts: List<String>): Boolean =
        CopyAppProtocol.isPinnedApiHost(host, pinnedHosts)

    fun accountHeaders(
        store: SiteSessionStore?,
        siteId: SiteId,
        expectedEpoch: Long?,
        isPinnedHost: Boolean,
        switchedMessage: String,
    ): Map<String, String> = CopyAppProtocol.accountHeaders(
        store = store,
        siteId = siteId,
        expectedEpoch = expectedEpoch,
        isPinnedHost = isPinnedHost,
        switchedMessage = switchedMessage,
    )

    fun buildHotmangaHeaders(token: String? = null): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("platform", "3")
        put("User-Agent", SiteNetworkProfile.DEFAULT_MOBILE_UA)
        put("webp", "1")
        put("version", HOTMANGA_WEB_VERSION)
        put("X-Requested-With", "com.manga2020.app")
        if (!token.isNullOrBlank()) {
            put("Authorization", "Token $token")
        }
    }

    fun encodeLoginPassword(password: String, salt: Int): String =
        CopyAppProtocol.encodeLoginPassword(password, salt)

    fun stripCoverSize(cover: String): String = CopyAppProtocol.stripCoverSize(cover)

    fun isIpOrClientBlocked210(code: Int, message: String): Boolean =
        CopyAppProtocol.isIpOrClientBlocked210(code, message)

    fun parseComicSummary(
        rawObj: JsonObject,
        siteId: SiteId,
        baseUrl: String,
        comicWebPathPrefix: String = "/comic",
    ): MediaItem? {
        val obj = rawObj.safeObject("comic") ?: rawObj
        val name = obj.safeString("name").takeIf { it.isNotBlank() } ?: return null
        val pathWord = obj.safeString("path_word").takeIf { it.isNotBlank() } ?: return null
        val authors = obj.safeArray("author").orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val aName = a.safeString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val aId = a.safeString("path_word").ifBlank { aName }
            AuthorRef(id = aId, name = aName)
        }
        val tags = parseComicTags(obj)
        val popular = obj.safeLong("popular")?.takeIf { it > 0 }
        val updated = obj.safeString("datetime_updated").takeIf { it.isNotBlank() }
        return MediaItem(
            siteId = siteId,
            id = pathWord,
            url = "$baseUrl$comicWebPathPrefix/$pathWord",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(name),
            coverUrl = stripCoverSize(obj.safeString("cover")),
            views = popular,
            dateLabel = updated,
            author = authors.firstOrNull(),
            tags = tags,
        )
    }

    fun parseComicMetadata(comic: JsonObject): ComicMetadata {
        val authors = comic.safeArray("author").orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val aName = a.safeString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val aId = a.safeString("path_word").ifBlank { aName }
            AuthorRef(id = aId, name = HtmlUrlCleaner.cleanText(aName))
        }
        val tags = parseComicTags(comic)

        val statusLabel = comic.safeObject("status")?.safeString("display")?.takeIf { it.isNotBlank() }
        val regionLabel = comic.safeObject("region")?.safeString("display")?.takeIf { it.isNotBlank() }
        val restrictLabel = comic.safeObject("restrict")?.safeString("display")?.takeIf { it.isNotBlank() }
        val alias = comic.safeString("alias").takeIf { it.isNotBlank() }
        val brief = HtmlUrlCleaner.cleanText(comic.safeString("brief"))
        val metaLine = listOfNotNull(regionLabel, statusLabel, restrictLabel).joinToString(" · ")
        val description = buildString {
            if (metaLine.isNotEmpty()) append(metaLine)
            if (!alias.isNullOrBlank()) {
                if (isNotEmpty()) append("\n")
                append("别名：").append(HtmlUrlCleaner.cleanText(alias))
            }
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
        val comicUuid = comic.safeString("uuid").takeIf { it.isNotBlank() }
        val lastChapterName = comic.safeObject("last_chapter")?.safeString("name")?.takeIf { it.isNotBlank() }
        val categories = buildList {
            if (!regionLabel.isNullOrBlank()) add(TagRef(slug = regionLabel, label = regionLabel, namespace = "region"))
            if (!statusLabel.isNullOrBlank()) add(TagRef(slug = statusLabel, label = statusLabel, namespace = "status"))
        }
        return ComicMetadata(
            authors = authors,
            tags = tags,
            description = description,
            statusLabel = statusLabel,
            popular = comic.safeLong("popular")?.takeIf { it > 0 },
            updatedAt = comic.safeString("datetime_updated").takeIf { it.isNotBlank() },
            comicUuid = comicUuid,
            regionLabel = regionLabel,
            lastChapterName = lastChapterName,
            categories = categories,
        )
    }

    private val COMIC_TAG_FIELDS = listOf("theme", "females", "males")

    private fun parseComicTags(comic: JsonObject): List<TagRef> = buildList {
        for (field in COMIC_TAG_FIELDS) {
            comic.safeArray(field).orEmpty().forEach { element ->
                val tag = element as? JsonObject ?: return@forEach
                val name = tag.safeString("name").takeIf { it.isNotBlank() } ?: return@forEach
                val slug = tag.safeString("path_word").ifBlank { name }
                add(TagRef(slug = slug, label = HtmlUrlCleaner.cleanText(name)))
            }
        }
    }.distinctBy { it.slug }

    /**
     * Extracts chapter image URLs and restores real page order when the API provides
     * a valid `words` index permutation (used by CopyManga `/chapter2/`).
     */
    fun orderChapterImages(chapterObj: JsonObject): List<String> {
        val rawUrls = (chapterObj["contents"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.safeString("url")?.takeIf { it.isNotBlank() }
        }
        if (rawUrls.isEmpty()) return emptyList()
        val wordsArr = chapterObj["words"] as? JsonArray ?: return rawUrls
        if (wordsArr.size != rawUrls.size) return rawUrls
        val indices = wordsArr.mapNotNull { it.safePrimitiveContent()?.toIntOrNull() }
        if (indices.size != rawUrls.size) return rawUrls
        if (indices.toSet().size != rawUrls.size || indices.any { it !in rawUrls.indices }) {
            return rawUrls
        }
        val ordered = MutableList(rawUrls.size) { "" }
        for (i in rawUrls.indices) {
            ordered[indices[i]] = rawUrls[i]
        }
        return ordered.filter { it.isNotBlank() }
    }

    fun parseApiErrorOrNull(
        code: Int,
        message: String,
        siteId: SiteId,
    ): SiteException? = CopyAppProtocol.parseApiErrorOrNull(code, message, siteId)
}
