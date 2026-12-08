package com.raven.app.feature.player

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
