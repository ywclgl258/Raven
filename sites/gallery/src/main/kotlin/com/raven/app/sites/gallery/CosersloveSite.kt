package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * CosersLove (`https://coserslove.com`) Astro markup constants and URL helpers.
 * Every regex escapes literal `}` / `]` for Android ART ICU safety.
 */
internal object CosersloveSite {
    const val HOST = "coserslove.com"
    const val MEDIA_HOST = "img.coserslove.com"
    const val ORIGIN = "https://$HOST"

    const val GRID_SELECTOR = "div.masonry-grid"
    const val CARD_SELECTOR = "$GRID_SELECTOR article.masonry-item"
    const val FALLBACK_CARD_SELECTOR = "main article:has(a[href*=/album/])"
    const val ALBUM_LINK_SELECTOR = "a[href*=/album/]"
    const val PAGINATION_LINK_SELECTOR =
        "nav[aria-label=Pagination] a[href], nav[aria-label*=分页] a[href], .pagination a[href]"

    const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    val uuidRegex = Regex(UUID_PATTERN)
    val albumPathRegex = Regex("/album/($UUID_PATTERN)/?", RegexOption.IGNORE_CASE)
    val coserPathRegex = Regex("/coser/($UUID_PATTERN)(?:/page/([1-9][0-9]*))?/?", RegexOption.IGNORE_CASE)
    val coserOnclickPathRegex = Regex("/coser/($UUID_PATTERN)", RegexOption.IGNORE_CASE)
    val picPathRegex = Regex(
        "/pic/($UUID_PATTERN)/($UUID_PATTERN)/([a-zA-Z0-9_-]+)\\.(avif|webp|jpe?g|png)",
        RegexOption.IGNORE_CASE,
    )
    val picUrlInTextRegex = Regex(
        "(?:https://img\\.coserslove\\.com)?(/pic/($UUID_PATTERN)/($UUID_PATTERN)/([a-zA-Z0-9_-]+)\\.(avif|webp|jpe?g|png))",
        RegexOption.IGNORE_CASE,
    )
    val pagePathRegex = Regex("/page/([1-9][0-9]*)/?")
    val trailingPageRegex = Regex("^(.*)/page/([1-9][0-9]*)/?$")
    /** Reader pagination: `/album/{uuid}/N` (N ≥ 2; page 1 is `/album/{uuid}` itself). */
    val albumReaderPageRegex = Regex("^/album/($UUID_PATTERN)/([1-9][0-9]*)/?$", RegexOption.IGNORE_CASE)
    val aspectClassRegex = Regex("\\baspect-\\[(\\d+(?:\\.\\d+)?)/(\\d+(?:\\.\\d+)?)\\]")
    val titleSuffixRegex = Regex(
        "\\s*[-|–—]\\s*(?:CosersLove|Cosers爱)(?:\\.com)?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    val countNumberRegex = Regex("(\\d+(?:,\\d{3})*)")
    val pageFragmentRegex = Regex("^p=([1-9][0-9]*)$", RegexOption.IGNORE_CASE)

    val emptyListingHints = listOf(
        "没有找到",
        "未找到",
        "暂无图集",
        "暂无结果",
        "暂无内容",
        "no results",
        "no albums",
        "0 个结果",
        "0 results",
    )

    /** Only the three variants the image host actually serves: md / lg / xl. */
    private val variantRankMap = mapOf(
        "orig" to 60, "original" to 60, "raw" to 60, "source" to 60,
        "full" to 50, "xl" to 50, "2xl" to 50, "uhd" to 50, "4k" to 50,
        "lg" to 40, "large" to 40, "hd" to 40, "high" to 40,
        "md" to 20, "medium" to 20, "preview" to 20,
        "sm" to 10, "small" to 10, "thumb" to 10, "thumbnail" to 10, "xs" to 10,
    )

    fun isUuid(id: String): Boolean = uuidRegex.matches(id)

    fun pageNumber(path: String): Int? = pagePathRegex.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()

    fun extractAlbumIdFromPath(rawPath: String): String? =
        albumPathRegex.matchEntire(rawPath)?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    fun parsePageFragment(rawFragment: String?): Int? {
        val frag = rawFragment?.trim().orEmpty()
        return pageFragmentRegex.matchEntire(frag)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun splitTrailingPage(rawPath: String): Pair<String, Int?> {
        val match = trailingPageRegex.matchEntire(rawPath) ?: return rawPath to null
        val base = match.groupValues[1].ifEmpty { "/" }
        return base to match.groupValues[2].toIntOrNull()
    }

    /** `/album/{uuid}/N` → (uuid, N); returns null for the bare `/album/{uuid}`. */
    fun parseAlbumReaderPage(rawPath: String): Pair<String, Int>? =
        albumReaderPageRegex.matchEntire(rawPath)?.groupValues?.let { it[1].lowercase(java.util.Locale.ROOT) to it[2].toInt() }

    fun variantRank(variant: String): Int = variantRankMap[variant.lowercase(Locale.ROOT)] ?: 30

    fun normalizeAlbumPicUrl(raw: String, albumId: String): PicVariant? {
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(raw, "https://$MEDIA_HOST/") ?: return null
        val uri = GalleryUrlUtils.parseUri(resolved) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(MEDIA_HOST, ignoreCase = true) ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        val match = picPathRegex.matchEntire(uri.rawPath.orEmpty()) ?: return null
        if (!match.groupValues[1].equals(albumId, ignoreCase = true)) return null
        val variant = match.groupValues[3]
        return PicVariant(
            imageUuid = match.groupValues[2].lowercase(Locale.ROOT),
            variant = variant,
            url = "https://$MEDIA_HOST${uri.rawPath}",
            rank = variantRank(variant),
        )
    }

    fun isTrustedMediaUrl(raw: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(raw) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(MEDIA_HOST, ignoreCase = true) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    fun isChromeNavigationElement(element: Element): Boolean =
        element.closest("header, footer, nav") != null

    fun looksLikeEmptyListing(document: Document): Boolean {
        val main = document.selectFirst("main") ?: return false
        val text = HtmlUrlCleaner.cleanText(main.text()).lowercase(Locale.ROOT)
        return emptyListingHints.any { text.contains(it) }
    }
}
