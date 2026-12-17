package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFolderAndDlsiteTest {

    // ---- Folder normalization & default selection ----

    @Test
    fun `format folder suffix is stripped so mp3 and wav variants share one folder`() {
        assertEquals("本編", normalizeAudioFolderPath("本編/MP3"))
        assertEquals("本編", normalizeAudioFolderPath("本編/WAV"))
        assertEquals("本編", normalizeAudioFolderPath("本編"))
        assertEquals("SE有", normalizeAudioFolderPath("SE有"))
        assertEquals("特典/画像", normalizeAudioFolderPath("特典/画像"))
        assertNull(normalizeAudioFolderPath(null))
        assertNull(normalizeAudioFolderPath("  "))
        assertNull(normalizeAudioFolderPath("MP3"))
    }

    @Test
    fun `parseAudioTrackEntry normalizes nested format path into content folder`() {
        val entry = parseAudioTrackEntry(3, "本編/MP3 · 01. 嫉妬.mp3 (05:23)", "MP3")
        assertEquals(3, entry.index)
        assertEquals("本編", entry.folder)
        assertEquals("01. 嫉妬.mp3 (05:23)", entry.title)
    }

    @Test
    fun `default folder prefers base audio folder names over sibling variants`() {
        assertEquals("本編", resolveDefaultAudioFolder(listOf("SE有", "本編", "SE無")))
        assertEquals("本篇", resolveDefaultAudioFolder(listOf("特典", "本篇")))
        assertEquals("基础音频", resolveDefaultAudioFolder(listOf("SE有", "基础音频")))
        assertEquals("MAIN", resolveDefaultAudioFolder(listOf("bonus", "MAIN")))
    }

    @Test
    fun `default folder falls back to first tree folder and null for single folder lists`() {
        assertEquals("SE有", resolveDefaultAudioFolder(listOf("SE有", "SE無", "特典")))
        assertNull(resolveDefaultAudioFolder(listOf("SE有")))
        assertNull(resolveDefaultAudioFolder(emptyList()))
    }

    @Test
    fun `default start track index points at first track of the base folder`() {
        val tracks = listOf(
            parseAudioTrackEntry(0, "SE有 · 01.mp3", ""),
            parseAudioTrackEntry(1, "本編 · 01.mp3", ""),
            parseAudioTrackEntry(2, "本編 · 02.mp3", ""),
        )
        val state = sampleUiState(tracks = tracks, folders = listOf("SE有", "本編"))
        assertEquals(1, defaultStartTrackIndex(state))
    }

    @Test
    fun `filterAudioTracks keeps only the selected folder`() {
        val tracks = listOf(
            parseAudioTrackEntry(0, "SE有 · 01.mp3", ""),
            parseAudioTrackEntry(1, "本編 · 01.mp3", ""),
            parseAudioTrackEntry(2, "本編 · 02.mp3", ""),
        )
        assertEquals(listOf(1, 2), filterAudioTracks(tracks, "本編").map { it.index })
        assertEquals(3, filterAudioTracks(tracks, null).size)
    }

    @Test
    fun `audio tag display labels strip hash prefix and simplify traditional Chinese`() {
        assertEquals("同性爱者", audioTagDisplayLabel(TagRef(slug = "同性愛者", label = "#同性愛者", namespace = "tag")))
        assertEquals("男无", audioTagDisplayLabel(TagRef(slug = "男無", label = "男無", namespace = "tag")))
        assertEquals("日本語", audioTagDisplayLabel(TagRef(slug = "\$lang:JPN\$", label = "日本語", namespace = "language")))
        assertEquals("星愛", audioTagDisplayLabel(TagRef(slug = "star", label = "星愛", namespace = "character")))
        assertEquals("无", audioTagDisplayLabel(TagRef(slug = "#無", label = "")))
    }

    // ---- DLsite ----

    @Test
    fun `product code extraction handles ids urls and case`() {
        assertEquals("RJ01234567", DlsiteWorkIds.extractProductCode("RJ01234567"))
        assertEquals("RJ01234567", DlsiteWorkIds.extractProductCode("rj01234567"))
        assertEquals(
            "RJ01234567",
            DlsiteWorkIds.extractProductCode("https://www.dlsite.com/maniax/work/=/product_id/RJ01234567.html"),
        )
        assertEquals("VJ01001234", DlsiteWorkIds.extractProductCode("VJ01001234"))
        assertNull(DlsiteWorkIds.extractProductCode("171884"))
        assertNull(DlsiteWorkIds.extractProductCode(null))
    }

    @Test
    fun `product url maps code prefix to dlsite section`() {
        assertEquals(
            "https://www.dlsite.com/maniax/work/=/product_id/RJ01234567.html",
            DlsiteWorkIds.productUrl("rj01234567"),
        )
        assertEquals(
            "https://www.dlsite.com/pro/work/=/product_id/VJ01001234.html",
            DlsiteWorkIds.productUrl("VJ01001234"),
        )
        assertEquals(
            "https://www.dlsite.com/girls/work/=/product_id/BJ01234567.html",
            DlsiteWorkIds.productUrl("BJ01234567"),
        )
    }

    @Test
    fun `parser extracts full work detail from new dlsite layout`() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://img.dlsite.test/og.jpg" />
                <meta property="og:description" content="OG 简介" />
                <title>テスト作品 [RJ01234567] | DLsite</title>
              </head>
              <body>
                <div id="work_name">テスト作品 ～癒しの音～</div>
                <div class="c-productStatsPc">
                  <div class="c-productStatsItemPc"><span class="c-productStatsItemPc__term">販売数：</span>
                    <span class="c-productStatsItemPc__value">169,850</span></div>
                  <div class="c-productStatsItemPc"><span class="c-productStatsItemPc__term">評価：</span>
                    <span class="c-productStatsItemPc__value">4.5 (4,007)</span></div>
                  <div class="c-productStatsItemPc"><span class="c-productStatsItemPc__term">お気に入り数：</span>
                    <span class="c-productStatsItemPc__value">4,233</span></div>
                  <div class="c-productStatsItemPc"><span class="c-productStatsItemPc__term">レビュー数：</span>
                    <span class="c-productStatsItemPc__value">52</span></div>
                </div>
                <dl class="c-productInfo">
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">サークル名</dt>
                    <dd class="c-productInfo__value"><div class="c-productInfo__maker">
                      <a class="c-productInfo__makerName">癒し工房</a><span class="toolChip">5,727</span></div></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">販売日</dt>
                    <dd class="c-productInfo__value">2022年9月30日</dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">シリーズ名</dt>
                    <dd class="c-productInfo__value">癒しシリーズ</dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">作者</dt>
                    <dd class="c-productInfo__value"><a>作者A</a></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">シナリオ</dt>
                    <dd class="c-productInfo__value"><a>脚本B</a></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">イラスト</dt>
                    <dd class="c-productInfo__value"><a>画师C</a></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">声優</dt>
                    <dd class="c-productInfo__value"><a>あおい</a> / <a>ひなた</a></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">年齢指定</dt>
                    <dd class="c-productInfo__value">R18</dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">作品形式</dt>
                    <dd class="c-productInfo__value">ボイス・ASMR</dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">ファイル形式</dt>
                    <dd class="c-productInfo__value">WAV / MP3同梱</dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">対応言語</dt>
                    <dd class="c-productInfo__value"><span>中国語(簡体字)</span><span>日本語</span></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">ジャンル</dt>
                    <dd class="c-productInfo__value"><a class="tag_general">ASMR</a><a class="tag_general">癒し</a></dd></div>
                  <div class="c-productInfo__item"><dt class="c-productInfo__key">ファイル容量</dt>
                    <dd class="c-productInfo__value">973.99MB</dd></div>
                </dl>
                <div class="c-workEdition">
                  <a class="c-workEdition__item"><dl><dt class="c-workEdition__itemLabel">完全版</dt>
                    <dd><span class="app-price"><span class="app-price_base">847</span><span class="app-price_suffix">円</span></span></dd></dl></a>
                  <a class="c-workEdition__item"><dl><dt class="c-workEdition__itemLabel">無料版</dt>
                    <dd><span class="app-price"><span class="app-price_base">0</span><span class="app-price_suffix">円</span></span></dd></dl></a>
                </div>
                <section class="c-productContent">
                  <h3 class="headline__title"><span>ストーリー</span></h3>
                  <div class="c-productContent__text">一行目<br>二行目</div>
                  <div class="c-productContent__text">段落二</div>
                </section>
                <div class="c-productContent__trackListItem">
                  <span class="c-productContent__trackItemTitle">トラック1:癒し</span>
                  <span class="c-productContent__trackItemTime">04:20</span>
                </div>
                <div class="c-productContent__trackListItem">
                  <span class="c-productContent__trackItemTitle">トラック2:耳かき</span>
                  <span class="c-productContent__trackItemTime">15:11</span>
                </div>
                <div class="work_slider">
                  <img src="//img.dlsite.test/RJ01234567_img_main.jpg" />
                  <img src="//img.dlsite.test/RJ01234567_img_smp1.jpg" />
                  <img src="//img.dlsite.test/RJ01234567_img_main_240x240.jpg" />
                </div>
                <div class="c-productReview">
                  <span class="c-productReview__totalCount">52件</span>
                  <div class="c-productReview__genre"><a>メイド (18)</a><a>ASMR (16)</a></div>
                </div>
                <div class="c-review">
                  <div class="c-review__title">良い</div>
                  <div class="c-review__info">
                    <p class="c-review__writer">あほうとり さん</p>
                    <p class="c-review__date">2022年12月22日</p>
                  </div>
                  <p class="c-review__desc">とても癒されました。</p>
                  <div class="c-review__reference">3人 が役に立ったと答えています</div>
                  <div class="c-review__genres"><a>ASMR</a><a>癒し</a></div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detail = DlsiteDetailParser.parse(html, "RJ01234567")

        assertEquals("テスト作品 ～癒しの音～", detail.title)
        assertEquals("癒し工房", detail.circle)
        assertEquals("5,727", detail.circleFollowers)
        assertEquals("2022年9月30日", detail.releaseDate)
        assertEquals("癒しシリーズ", detail.seriesName)
        assertEquals("R18", detail.ageRating)
        assertEquals("ボイス・ASMR", detail.workFormats)
        assertEquals("WAV / MP3同梱", detail.fileFormats)
        assertEquals("973.99MB", detail.fileSize)
        assertEquals(listOf("中国語(簡体字)", "日本語"), detail.languages)
        assertEquals(listOf("ASMR", "癒し"), detail.genres)
        assertEquals(
            listOf("作者" to "作者A", "シナリオ" to "脚本B", "イラスト" to "画师C", "声優" to "あおい / ひなた"),
            detail.creators.map { it.role to it.name },
        )
        assertEquals("169,850", detail.salesCount)
        assertEquals("4.5", detail.rating)
        assertEquals("4,007", detail.ratingCount)
        assertEquals("4,233", detail.favoritesCount)
        assertEquals("52", detail.reviewCount)
        assertEquals(listOf(DlsiteEdition("完全版", "847円"), DlsiteEdition("無料版", "0円")), detail.editions)
        assertEquals("https://img.dlsite.test/RJ01234567_img_main.jpg", detail.coverUrl)
        assertEquals(
            listOf(
                "https://img.dlsite.test/RJ01234567_img_main.jpg",
                "https://img.dlsite.test/RJ01234567_img_smp1.jpg",
            ),
            detail.sampleImages,
        )
        val section = detail.sections.single()
        assertEquals("ストーリー", section.title)
        assertEquals(listOf("一行目\n二行目", "段落二"), section.paragraphs)
        assertEquals(
            listOf(DlsiteTrack("トラック1:癒し", "04:20"), DlsiteTrack("トラック2:耳かき", "15:11")),
            detail.tracks,
        )
    }

    @Test
    fun `parser falls back to legacy outline layout and og tags`() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://img.dlsite.test/RJ01234567.jpg" />
                <meta property="og:description" content="フォールバック説明" />
                <title>テスト作品 [RJ01234567] | DLsite</title>
              </head>
              <body>
                <h1 id="work_name">レガシー作品</h1>
                <table id="work_outline">
                  <tr><th>サークル名</th><td><a>癒し工房</a></td></tr>
                  <tr><th>声優</th><td><a>あおい</a> / <a>ひなた</a></td></tr>
                  <tr><th>販売日</th><td>2024年05月01日</td></tr>
                  <tr><th>年齢指定</th><td>18禁</td></tr>
                  <tr><th>シリーズ名</th><td>癒しシリーズ</td></tr>
                  <tr><th>作品形式</th><td>音声・ASMR</td></tr>
                  <tr><th>ファイル容量</th><td>総計 1.2GB</td></tr>
                </table>
                <a class="genre">ASMR</a><a class="genre">癒し</a>
                <span itemprop="ratingValue">4.62</span>
                <span itemprop="ratingCount">128</span>
              </body>
            </html>
        """.trimIndent()

        val detail = DlsiteDetailParser.parse(html, "RJ01234567")

        assertEquals("レガシー作品", detail.title)
        assertEquals("癒し工房", detail.circle)
        assertEquals("2024年05月01日", detail.releaseDate)
        assertEquals("18禁", detail.ageRating)
        assertEquals("癒しシリーズ", detail.seriesName)
        assertEquals("音声・ASMR", detail.workFormats)
        assertEquals("総計 1.2GB", detail.fileSize)
        assertEquals(listOf("ASMR", "癒し"), detail.genres)
        assertEquals("https://img.dlsite.test/RJ01234567.jpg", detail.coverUrl)
        assertEquals("4.62", detail.rating)
        assertEquals("128", detail.ratingCount)
        assertEquals("あおい / ひなた", detail.creators.firstOrNull { it.role == "声優" }?.name)
        assertTrue(detail.description.orEmpty().contains("フォールバック"))
    }

    @Test
    fun `parser falls back to og description and title when structured nodes are missing`() {
        val html = """
            <html>
              <head>
                <meta property="og:description" content="OG 简介" />
                <title>遅延作品 [RJ00000001] | DLsite</title>
              </head>
              <body></body>
            </html>
        """.trimIndent()

        val detail = DlsiteDetailParser.parse(html, "RJ00000001")

        assertEquals("遅延作品", detail.title)
        assertEquals("OG 简介", detail.description)
        assertNull(detail.circle)
        assertTrue(detail.creators.isEmpty())
    }

    private fun sampleUiState(
        tracks: List<AudioTrackEntry>,
        folders: List<String>,
    ): AudioWorkUiState = AudioWorkUiState(
        route = RavenRoute.AudioWork(siteId = "asmr100", mediaId = "RJ01234567", url = ""),
        isLoading = false,
        tracks = tracks,
        trackFolders = folders,
        playback = null,
        repeatMode = AudioRepeatMode.SEQUENTIAL,
        sleepTimer = AudioSleepTimerState(),
    )
}
