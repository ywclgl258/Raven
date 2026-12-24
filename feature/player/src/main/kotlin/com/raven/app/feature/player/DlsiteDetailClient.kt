package com.raven.app.feature.player

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.sitespi.LruCache
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** DLsite 作品详情（抓取自对应 RJ/BJ/VJ 作品页，仅用于展示）。 */
data class DlsiteWorkDetail(
    val productCode: String,
    val productUrl: String,
    val title: String,
    val circle: String?,
    val circleFollowers: String?,
    val seriesName: String?,
    val releaseDate: String?,
    val ageRating: String?,
    val workFormats: String?,
    val fileFormats: String?,
    val fileSize: String?,
    val languages: List<String>,
    val genres: List<String>,
    val creators: List<DlsiteCreator>,
    val coverUrl: String?,
    val sampleImages: List<String>,
    val salesCount: String?,
    val rating: String?,
    val ratingCount: String?,
    val favoritesCount: String?,
    val reviewCount: String?,
    val editions: List<DlsiteEdition>,
    val sections: List<DlsiteContentSection>,
    val tracks: List<DlsiteTrack>,
    val description: String?,
)

/** 制作人员（作者 / シナリオ / イラスト / 声優 等）。 */
data class DlsiteCreator(val role: String, val name: String)

/** 版本与价格，例如 `完全版 847円`。 */
data class DlsiteEdition(val label: String, val price: String)

/** 作品内容分节（注意事項 / ストーリー / ポイント / キャラ紹介 ...）。 */
data class DlsiteContentSection(val title: String?, val paragraphs: List<String>)

/** 曲目条目（含时长）。 */
data class DlsiteTrack(val title: String, val time: String?)

internal object DlsiteWorkIds {
    private val productCodeRegex = Regex("[RBV]J\\d{6,}", RegexOption.IGNORE_CASE)

    /** 从任意文本/URL 中提取 RJ/BJ/VJ 商品编号（大写规范化）；无则 `null`。 */
    fun extractProductCode(raw: String?): String? =
        raw?.let { productCodeRegex.find(it)?.value?.uppercase() }

    /** 商品页 URL：`RJ` → maniax、`VJ` → pro、`BJ` → girls。 */
    fun productUrl(productCode: String): String {
        val normalized = productCode.uppercase()
        val section = when {
            normalized.startsWith("VJ") -> "pro"
            normalized.startsWith("BJ") -> "girls"
            else -> "maniax"
        }
        return "https://www.dlsite.com/$section/work/=/product_id/$normalized.html"
    }
}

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

    fun parse(html: String, productCode: String): DlsiteWorkDetail =
        nativeParse(html, productCode) ?: fallbackParse(html, productCode)

    private fun nativeParse(html: String, productCode: String): DlsiteWorkDetail? =
        RustParsers.request(726, {
            text(html)
            text(productCode)
        }) {
            fun optionalText() = text().ifEmpty { null }
            fun texts() = List(count(Int.SIZE_BYTES)) { text() }

            DlsiteWorkDetail(
                productCode = text(),
                productUrl = text(),
                title = text(),
                circle = optionalText(),
                circleFollowers = optionalText(),
                seriesName = optionalText(),
                releaseDate = optionalText(),
                ageRating = optionalText(),
                workFormats = optionalText(),
                fileFormats = optionalText(),
                fileSize = optionalText(),
                coverUrl = optionalText(),
                salesCount = optionalText(),
                rating = optionalText(),
                ratingCount = optionalText(),
                favoritesCount = optionalText(),
                reviewCount = optionalText(),
                description = optionalText(),
                languages = texts(),
                genres = texts(),
                sampleImages = texts(),
                creators = List(count(8)) { DlsiteCreator(text(), text()) },
                editions = List(count(8)) { DlsiteEdition(text(), text()) },
                sections = List(count(8)) { DlsiteContentSection(optionalText(), texts()) },
                tracks = List(count(8)) { DlsiteTrack(text(), optionalText()) },
            )
        }

    private fun fallbackParse(html: String, productCode: String): DlsiteWorkDetail {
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

/**
 * DLsite 作品页抓取器（R18 页面仅允许登录/年龄确认后的浏览器访问，这里抓公开作品页）。
 *
 * 使用无站点 Cookie 的 [client]（[RavenOkHttpPool.externalApiClient]），不携带任何 Raven 站点凭据，
 * 响应按商品编号缓存 [CACHE_TTL_MS]，避免重复打开详情面板时反复请求。
 */
class DlsiteDetailClient(
    private val client: OkHttpClient,
) {
    private val cache = LruCache<String, DlsiteWorkDetail>(maxEntries = 24, ttlMs = CACHE_TTL_MS)

    suspend fun load(productCode: String): DlsiteWorkDetail {
        val normalized = productCode.uppercase()
        cache.get(normalized)?.let { return it }
        val detail = fetch(normalized)
        cache.put(normalized, detail)
        return detail
    }

    private suspend fun fetch(productCode: String): DlsiteWorkDetail = withContext(Dispatchers.IO) {
        val url = DlsiteWorkIds.productUrl(productCode)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "ja,zh-CN;q=0.8,en;q=0.6")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        try {
            client.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    throw DlsiteDetailException("DLsite 返回 HTTP ${response.code}，作品页可能已下架")
                }
                val html = response.body.string()
                DlsiteDetailParser.parse(html, productCode)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: DlsiteDetailException) {
            throw failure
        } catch (failure: IOException) {
            RavenLog.w("DlsiteDetail", "fetch failed for $productCode: ${failure.javaClass.simpleName}")
            throw DlsiteDetailException("无法连接 DLsite，请检查网络或代理后重试", failure)
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 30L * 60L * 1_000L
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    }
}

/** 用户可见的 DLsite 抓取失败（网络/下架/页面结构变化）。 */
class DlsiteDetailException(message: String, cause: Throwable? = null) : Exception(message, cause)
