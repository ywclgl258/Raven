package com.raven.app.feature.player

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.executeExternalPublicGet
import com.raven.app.core.sitespi.LruCache
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request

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
        checkNotNull(nativeParse(html, productCode)) {
            "Rust DLsite parser (op 726) unavailable for $productCode"
        }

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
}

/**
 * DLsite 作品页抓取器（R18 页面仅允许登录/年龄确认后的浏览器访问，这里抓公开作品页）。
 *
 * 使用无站点 Cookie 的 [client]（[RavenOkHttpPool.externalApiClient]），不携带任何 Raven 站点凭据，
 * 响应按商品编号缓存 [CACHE_TTL_MS]，避免重复打开详情面板时反复请求。
 */
class DlsiteDetailClient(
    private val client: RavenHttpClient,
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
            executeExternalPublicGet(client, request) { response ->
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
