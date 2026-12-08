package com.raven.app.feature.player

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * 纯函数解析 DLsite 作品页（2026 新版 BEM DOM，兼容旧版 `#work_outline` 表格）。
 *
 * 新版关键选择器：
 * - 标题 `#work_name`；统计 `.c-productStatsItemPc`（販売数/評価/お気に入り/レビュー数）
 * - 信息行 `dl .c-productInfo__item`（`__key` + `__value`），社团 `.c-productInfo__makerName`
 * - 版本价格 `.c-workEdition__item`
 * - 作品内容 `section.c-productContent`（`h3` 标题 + `.c-productContent__text` 正文）
 * - 曲目 `.c-productContent__trackListItem`（`__trackItemTitle` + `__trackItemTime`）
 * - 样例图 `.work_slider img`（排除 100x100 / 240x240 缩略图）
 * - 评论 `.c-review`（`__writer/__date/__title/__desc/__genres`）与 `.c-productReview__genre a` 摘要
 */
internal object DlsiteDetailParser {

    fun parse(html: String, productCode: String): DlsiteWorkDetail {
        val doc = Jsoup.parse(html)
        val normalized = productCode.uppercase()
        val infoItems = doc.select("dl .c-productInfo__item")
        fun infoValue(vararg keyParts: String): Element? = infoItems.firstOrNull { item ->
            val key = item.selectFirst(".c-productInfo__key")?.text().orEmpty()
            keyParts.any { key.contains(it) }
        }?.selectFirst(".c-productInfo__value")

        fun links(keyPart: String, selector: String): List<String> =
            infoValue(keyPart)?.select(selector)?.mapNotNull { it.text().trim().takeIf(String::isNotEmpty) }
                ?.distinct().orEmpty()

        val circleValue = infoValue("サークル名", "社团名", "社團名")
        val stats = parseStats(doc)
        val sampleImages = parseSampleImages(doc)
        val legacy = legacyRows(doc)

        return DlsiteWorkDetail(
            productCode = normalized,
            productUrl = DlsiteWorkIds.productUrl(normalized),
            title = doc.selectFirst("#work_name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: legacy["work_name"]
                ?: doc.title().substringBefore(" [").trim(),
            circle = circleValue?.selectFirst(".c-productInfo__makerName")?.text()?.trim()
                ?: infoValue("サークル名", "社团名", "社團名")?.text()?.trim()?.substringBefore(" フォロー")
                ?: legacy["サークル名"],
            circleFollowers = circleValue?.selectFirst(".toolChip")?.text()?.trim(),
            seriesName = infoValue("シリーズ名", "系列名")?.text()?.trim() ?: legacy["シリーズ名"],
            releaseDate = infoValue("販売日", "发售日")?.text()?.trim() ?: legacy["販売日"],
            ageRating = infoValue("年齢指定", "年龄指定")?.text()?.trim() ?: legacy["年齢指定"],
            workFormats = infoValue("作品形式")?.text()?.trim() ?: legacy["作品形式"],
            fileFormats = infoValue("ファイル形式", "文件格式")?.text()?.trim() ?: legacy["ファイル形式"],
            fileSize = infoValue("ファイル容量", "文件容量")?.text()?.trim() ?: legacy["ファイル容量"],
            languages = parseLanguages(infoValue("対応言語", "支持语言")),
            genres = links("ジャンル", "a.tag_general").ifEmpty { links("ジャンル", "a") }
                .ifEmpty { legacyGenres(doc) },
            creators = parseCreators({ key -> infoValue(key) }, { key, selector -> links(key, selector) }, legacy),
            coverUrl = sampleImages.firstOrNull()
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.startsWith("http") },
            sampleImages = sampleImages,
            salesCount = stats.sales,
            rating = stats.rating ?: doc.selectFirst("[itemprop=ratingValue]")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() },
            ratingCount = stats.ratingCount ?: doc.selectFirst("[itemprop=ratingCount]")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() },
            favoritesCount = stats.favorites,
            reviewCount = stats.reviews ?: doc.selectFirst(".c-productReview__totalCount")
                ?.text()?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() },
            editions = parseEditions(doc),
            sections = parseSections(doc),
            tracks = parseTracks(doc),
            description = doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim()
                ?.takeIf { it.isNotEmpty() },
        )
    }

    private data class Stats(
        val sales: String? = null,
        val rating: String? = null,
        val ratingCount: String? = null,
        val favorites: String? = null,
        val reviews: String? = null,
    )

    private val ratingRegex = Regex("""([\d.]+)\s*\(([\d,]+)\)""")

    private fun parseStats(doc: Document): Stats {
        var sales: String? = null
        var rating: String? = null
        var ratingCount: String? = null
        var favorites: String? = null
        var reviews: String? = null
        doc.select(".c-productStatsItemPc").forEach { item ->
            val term = item.selectFirst(".c-productStatsItemPc__term")?.text().orEmpty()
            val value = item.selectFirst(".c-productStatsItemPc__value")?.text()?.trim().orEmpty()
            when {
                term.contains("販売数") -> sales = value
                term.contains("評価") -> {
                    val match = ratingRegex.find(value)
                    rating = match?.groupValues?.get(1) ?: value.takeIf { it.isNotEmpty() }
                    ratingCount = match?.groupValues?.get(2)
                }
                term.contains("お気に入り") -> favorites = value
                term.contains("レビュー") -> reviews = value.filter(Char::isDigit).takeIf { it.isNotEmpty() }
            }
        }
        return Stats(sales, rating, ratingCount, favorites, reviews)
    }

    private fun parseLanguages(value: Element?): List<String> {
        if (value == null) return emptyList()
        val links = value.select("a").mapNotNull { it.text().trim().takeIf(String::isNotEmpty) }
        if (links.isNotEmpty()) return links.distinct()
        val spans = value.select("span").mapNotNull { it.text().trim().takeIf(String::isNotEmpty) }
        return spans.flatMap { span ->
            // 无锚点时按 `xx(xx)xx(xx)xx` 的语言边界拆开。
            Regex("(?<=\\))").split(span).ifEmpty { listOf(span) }
        }.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.distinct()
    }

    private fun parseCreators(
        infoValue: (String) -> Element?,
        links: (String, String) -> List<String>,
        legacy: Map<String, String>,
    ): List<DlsiteCreator> =
        listOf("作者", "シナリオ", "イラスト", "声優").mapNotNull { role ->
            val names = links(role, "a")
            val name = names.joinToString(" / ").ifBlank {
                infoValue(role)?.text()?.trim().orEmpty().ifBlank { legacy[role].orEmpty() }
            }
            name.takeIf { it.isNotBlank() }?.let { DlsiteCreator(role, it) }
        }

    private fun parseEditions(doc: Document): List<DlsiteEdition> =
        doc.select(".c-workEdition__item").mapNotNull { item ->
            val label = item.selectFirst(".c-workEdition__itemLabel")?.text()?.trim().orEmpty()
            val price = item.selectFirst(".app-price")?.text()?.trim().orEmpty()
            if (label.isEmpty() && price.isEmpty()) null else DlsiteEdition(label, price)
        }

    private fun parseSections(doc: Document): List<DlsiteContentSection> =
        doc.select("section.c-productContent").mapNotNull { section ->
            val title = section.selectFirst("h3")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            val paragraphs = section.select(".c-productContent__text")
                .mapNotNull { it.multilineText().takeIf(String::isNotEmpty) }
            if (paragraphs.isEmpty()) null else DlsiteContentSection(title, paragraphs)
        }

    private fun parseTracks(doc: Document): List<DlsiteTrack> =
        doc.select(".c-productContent__trackListItem").mapNotNull { item ->
            val title = item.selectFirst(".c-productContent__trackItemTitle")?.text()?.trim()
            if (title.isNullOrEmpty()) null else DlsiteTrack(
                title = title,
                time = item.selectFirst(".c-productContent__trackItemTime")?.text()?.trim(),
            )
        }

    private fun parseSampleImages(doc: Document): List<String> =
        doc.select(".work_slider img").mapNotNull { img ->
            val raw = img.attr("data-src").ifBlank { img.attr("src") }
            if (raw.isBlank() || raw.contains("_100x100") || raw.contains("_240x240")) return@mapNotNull null
            if (raw.startsWith("//")) "https:$raw" else raw
        }.distinct()

    /** 旧版页面回退：`th` 标签 → `td` 文本。 */
    private fun legacyRows(doc: Document): Map<String, String> {
        val table = doc.selectFirst("table#work_outline") ?: return emptyMap()
        return table.select("tr").mapNotNull { row ->
            val key = row.selectFirst("th")?.text()?.trim() ?: return@mapNotNull null
            val value = row.selectFirst("td")?.text()?.trim() ?: return@mapNotNull null
            key to value
        }.toMap()
    }

    private fun legacyGenres(doc: Document): List<String> =
        doc.select("a.genre").mapNotNull { it.text().trim().takeIf(String::isNotEmpty) }.distinct()

    /** 保留 `<br>` 换行与段落结构。 */
    private fun Element.multilineText(): String {
        val copy = clone()
        copy.select("br").forEach { it.replaceWith(TextNode("\n")) }
        return copy.wholeText()
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}