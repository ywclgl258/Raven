package com.raven.app.feature.player

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DlsiteRawResponseToCompleteResultTest {
    private fun assertNative(html: String, expected: DlsiteWorkDetail) {
        assumeTrue(RustParsers.available)
        val rejected = RustParsers.rejectedFrames()[726]
        RustContract.setLegacyForbidden(true)
        try {
            assertTrue(RustContract.legacyViolation())
            val actual = DlsiteDetailParser.parse(html.trimIndent(), expected.productCode.lowercase())
            assertEquals(rejected, RustParsers.rejectedFrames()[726])
            assertEquals(expected, actual)
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    private fun emptyDetail(code: String, section: String, title: String) = DlsiteWorkDetail(
        productCode = code,
        productUrl = "https://www.dlsite.com/$section/work/=/product_id/$code.html",
        title = title,
        circle = null,
        circleFollowers = null,
        seriesName = null,
        releaseDate = null,
        ageRating = null,
        workFormats = null,
        fileFormats = null,
        fileSize = null,
        languages = emptyList(),
        genres = emptyList(),
        creators = emptyList(),
        coverUrl = null,
        sampleImages = emptyList(),
        salesCount = null,
        rating = null,
        ratingCount = null,
        favoritesCount = null,
        reviewCount = null,
        editions = emptyList(),
        sections = emptyList(),
        tracks = emptyList(),
        description = null,
    )

    @Test
    fun bemPage() {
        fun info(key: String, value: String) = """
            <div class="c-productInfo__item"><dt class="c-productInfo__key">$key</dt>
            <dd class="c-productInfo__value">$value</dd></div>
        """
        fun stat(key: String, value: String) = """
            <div class="c-productStatsItemPc"><span class="c-productStatsItemPc__term">$key：</span>
            <span class="c-productStatsItemPc__value">$value</span></div>
        """
        val html = """
            <title>別名 [RJ123456]</title>
            <meta property="og:image" content="https://img.test/og.jpg">
            <meta property="og:description" content=" 説明 ">
            <h1 id="work_name">新作</h1>
            ${stat("販売数", "1,200")}
            ${stat("評価", "4.5 (1,111)")}
            ${stat("お気に入り数", "888")}
            ${stat("レビュー数", "１２件")}
            <dl>
              ${info("社團名", "<a class='c-productInfo__makerName'>音工房</a><span class='toolChip'>321</span>")}
              ${info("系列名", "旅")}
              ${info("发售日", "2026-01-02")}
              ${info("年龄指定", "全年齢")}
              ${info("作品形式", "音声")}
              ${info("文件格式", "WAV")}
              ${info("文件容量", "1GB")}
              ${info("支持语言", "<span>中国語(簡体字)日本語</span><span>日本語</span>")}
              ${info("ジャンル", "<a>他</a><a class='tag_general'>自然</a><a class='tag_general'>自然</a>")}
              ${info("声優", "<a>A</a><a>B</a><a>A</a>")}
              ${info("作者", "作家")}
              ${info("シナリオ", "<a>脚本家</a>")}
            </dl>
            <table id="work_outline"><tr><th>イラスト</th><td>画家</td></tr></table>
            <div class="work_slider">
              <img src="//img.test/1_100x100.jpg"><img data-src="//img.test/1.jpg" src="skip">
              <img src="https://img.test/1.jpg"><img src="//img.test/2_240x240.jpg">
              <img data-src=" " src="//img.test/2.jpg">
            </div>
            <div class="c-workEdition__item"><span class="c-workEdition__itemLabel">完全版</span>
              <span class="app-price"><span>847</span><span>円</span></span></div>
            <div class="c-workEdition__item"></div>
            <section class="c-productContent"><h3>内容</h3>
              <p class="c-productContent__text"> 一 <br> 二<br><br><br> 三 </p>
              <p class="c-productContent__text">終</p></section>
            <section class="c-productContent"><p class="c-productContent__text">補足</p></section>
            <section class="c-productContent"><h3>空</h3></section>
            <div class="c-productContent__trackListItem">
              <span class="c-productContent__trackItemTitle">海</span>
              <span class="c-productContent__trackItemTime">03:20</span></div>
            <div class="c-productContent__trackListItem"><b class="c-productContent__trackItemTitle">空</b></div>
            <div class="c-productContent__trackListItem"></div>
        """
        assertNative(
            html,
            emptyDetail("RJ123456", "maniax", "新作").copy(
                circle = "音工房",
                circleFollowers = "321",
                seriesName = "旅",
                releaseDate = "2026-01-02",
                ageRating = "全年齢",
                workFormats = "音声",
                fileFormats = "WAV",
                fileSize = "1GB",
                languages = listOf("中国語(簡体字)", "日本語"),
                genres = listOf("自然"),
                creators = listOf(
                    DlsiteCreator("作者", "作家"),
                    DlsiteCreator("シナリオ", "脚本家"),
                    DlsiteCreator("イラスト", "画家"),
                    DlsiteCreator("声優", "A / B"),
                ),
                coverUrl = "https://img.test/1.jpg",
                sampleImages = listOf("https://img.test/1.jpg", "https://img.test/2.jpg"),
                salesCount = "1,200",
                rating = "4.5",
                ratingCount = "1,111",
                favoritesCount = "888",
                reviewCount = "１２",
                editions = listOf(DlsiteEdition("完全版", "847円")),
                sections = listOf(
                    DlsiteContentSection("内容", listOf("一\n二\n\n三", "終")),
                    DlsiteContentSection(null, listOf("補足")),
                ),
                tracks = listOf(DlsiteTrack("海", "03:20"), DlsiteTrack("空", null)),
                description = "説明",
            ),
        )
    }

    @Test
    fun legacyOutline() {
        assertNative(
            """
                <title>別名 [BJ123456]</title><h1 id="work_name"> </h1>
                <table id="work_outline">
                  <tr><th>work_name</th><td>旧作</td></tr>
                  <tr><th>サークル名</th><td>工房</td></tr>
                  <tr><th>シリーズ名</th><td>花</td></tr>
                  <tr><th>販売日</th><td>2020年</td></tr>
                  <tr><th>年齢指定</th><td>全年齢</td></tr>
                  <tr><th>作品形式</th><td>音声</td></tr>
                  <tr><th>ファイル形式</th><td>MP3</td></tr>
                  <tr><th>ファイル容量</th><td>20MB</td></tr>
                  <tr><th>声優</th><td><a>A</a> / <a>B</a></td></tr>
                </table>
                <a class="genre">音楽</a><a class="genre">音楽</a>
                <span itemprop="ratingValue">4.62</span><span itemprop="ratingCount">128</span>
                <span class="c-productReview__totalCount">1,234件</span>
            """,
            emptyDetail("BJ123456", "girls", "旧作").copy(
                circle = "工房",
                seriesName = "花",
                releaseDate = "2020年",
                ageRating = "全年齢",
                workFormats = "音声",
                fileFormats = "MP3",
                fileSize = "20MB",
                creators = listOf(DlsiteCreator("声優", "A / B")),
                genres = listOf("音楽"),
                rating = "4.62",
                ratingCount = "128",
                reviewCount = "1234",
            ),
        )
    }

    @Test
    fun openGraphOnly() {
        assertNative(
            """
                <title>作品 [VJ123456] | DLsite</title>
                <meta property="og:image" content="https://img.test/cover.jpg">
                <meta property="og:description" content=" 紹介 ">
            """,
            emptyDetail("VJ123456", "pro", "作品").copy(
                coverUrl = "https://img.test/cover.jpg",
                description = "紹介",
            ),
        )
    }
}
