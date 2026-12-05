package com.raven.app.sites.gallery

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** `/cosers`, `/categories` and `/tags` directory parsing for CosersLove. */
internal object CosersloveDirectoryParser {

    fun parseDirectory(
        document: Document,
        section: String,
        descriptor: SiteDescriptor,
    ): List<DirectoryEntry> {
        val scope = document.selectFirst("main") ?: document.body()
        val entries = when (section) {
            CosersloveSections.DIR_COSERS -> parseCoserDirectory(scope, descriptor)
            CosersloveSections.DIR_CATEGORIES ->
                parseSlugDirectory(scope, pathPrefix = "/category/", kind = SearchScope.ALL, descriptor = descriptor)
            CosersloveSections.DIR_TAGS ->
                parseSlugDirectory(scope, pathPrefix = "/tag/", kind = SearchScope.TAG, descriptor = descriptor)
            else -> throw SiteException.Unsupported("Cosers爱 不支持目录分区：$section", descriptor.id)
        }
        if (entries.isEmpty() && !CosersloveSite.looksLikeEmptyListing(document)) {
            throw SiteException.ParseError("Cosers爱 目录未返回可识别条目", descriptor.id)
        }
        return entries
    }

    private fun parseCoserDirectory(scope: Element, descriptor: SiteDescriptor): List<DirectoryEntry> {
        val result = LinkedHashMap<String, DirectoryEntry>()
        for (anchor in scope.select("a[href*=/coser/]")) {
            if (CosersloveSite.isChromeNavigationElement(anchor)) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val coserId = CosersloveSite.coserPathRegex.matchEntire(uri.rawPath.orEmpty())
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: continue
            if (coserId in result) continue
            val (name, count) = extractDirectoryTitleAndCount(anchor)
            val cleanName = name.removePrefix("@").trim()
            if (cleanName.isBlank()) continue
            result[coserId] = DirectoryEntry(
                siteId = descriptor.id,
                id = coserId,
                title = cleanName,
                url = "${CosersloveSite.ORIGIN}/coser/$coserId",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                coverUrl = extractMediaImageUrl(anchor).orEmpty(),
                itemCount = count,
                kind = SearchScope.AUTHOR,
            )
        }
        for (button in scope.select("button[onclick*=/coser/]")) {
            if (CosersloveSite.isChromeNavigationElement(button)) continue
            val coserId = CosersloveSite.coserOnclickPathRegex.find(button.attr("onclick"))
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: continue
            if (coserId in result) continue
            val (name, count) = extractDirectoryTitleAndCount(button)
            val cleanName = name.removePrefix("@").trim()
            if (cleanName.isBlank()) continue
            result[coserId] = DirectoryEntry(
                siteId = descriptor.id,
                id = coserId,
                title = cleanName,
                url = "${CosersloveSite.ORIGIN}/coser/$coserId",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                itemCount = count,
                kind = SearchScope.AUTHOR,
            )
        }
        return result.values.toList()
    }

    private fun parseSlugDirectory(
        scope: Element,
        pathPrefix: String,
        kind: SearchScope,
        descriptor: SiteDescriptor,
    ): List<DirectoryEntry> {
        val result = LinkedHashMap<String, DirectoryEntry>()
        for (anchor in scope.select("a[href*=$pathPrefix]")) {
            if (CosersloveSite.isChromeNavigationElement(anchor)) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            if (!path.startsWith(pathPrefix)) continue
            val rawSegment = path.removePrefix(pathPrefix)
            if (rawSegment.isBlank() || '/' in rawSegment) continue
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSegment.replace("+", "%2B")).trim()
            if (slug.isBlank() || slug == "." || slug == ".." || '/' in slug || '\\' in slug) continue
            val key = slug.lowercase(Locale.ROOT)
            if (key in result) continue
            val (title, count) = extractDirectoryTitleAndCount(anchor)
            val cleanTitle = title.removePrefix("#").trim().ifBlank { slug }
            result[key] = DirectoryEntry(
                siteId = descriptor.id,
                id = slug,
                title = cleanTitle,
                url = "${CosersloveSite.ORIGIN}$pathPrefix${HtmlUrlCleaner.encodePathSegment(slug)}",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                coverUrl = extractMediaImageUrl(anchor).orEmpty(),
                itemCount = count,
                kind = kind,
            )
        }
        return result.values.toList()
    }

    private fun extractDirectoryTitleAndCount(element: Element): Pair<String, Int?> {
        val heading = element.selectFirst("h2, h3, h4, .name, .title")
        val countEl = element.select("span, small").lastOrNull { el ->
            el !== heading && CosersloveSite.countNumberRegex.matchEntire(el.text().trim()) != null
        }
        val count = countEl?.text()?.trim()?.replace(",", "")?.toIntOrNull()?.takeIf { it > 0 }
        val headingText = heading?.text()?.let(HtmlUrlCleaner::cleanText).orEmpty()
        if (headingText.isNotBlank()) return headingText to count

        val rawText = HtmlUrlCleaner.cleanText(element.text())
        if (count != null) {
            val trimmed = rawText.removeSuffix(countEl.text().trim()).trim()
            if (trimmed.isNotBlank()) return trimmed to count
        }
        return rawText to count
    }

    private fun extractMediaImageUrl(container: Element): String? {
        val img = container.selectFirst("img") ?: return null
        val raw = img.attr("data-src").ifBlank { img.attr("src") }
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(raw, "${CosersloveSite.ORIGIN}/") ?: return null
        return resolved.takeIf(CosersloveSite::isTrustedMediaUrl)
    }
}
