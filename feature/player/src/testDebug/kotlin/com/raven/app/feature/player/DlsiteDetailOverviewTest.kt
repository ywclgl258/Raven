package com.raven.app.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the DLsite detail overview blocks rendered from a fetched work detail. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DlsiteDetailOverviewTest {

    @get:Rule
    val compose = createComposeRule()

    private fun detail(
        circle: String? = "サークル名",
        circleFollowers: String? = "1,234",
        seriesName: String? = "系列名",
    ) = DlsiteWorkDetail(
        productCode = "RJ000000",
        productUrl = "https://example.invalid/work/RJ000000",
        title = "测试作品标题",
        circle = circle,
        circleFollowers = circleFollowers,
        seriesName = seriesName,
        releaseDate = "2024-01-01",
        ageRating = "全年齢",
        workFormats = "音声作品",
        fileFormats = "WAV / MP3",
        fileSize = "1.2GB",
        languages = listOf("日本語", "中文"),
        genres = listOf("癒し", "ASMR"),
        creators = listOf(DlsiteCreator(role = "声優", name = "声优名")),
        coverUrl = null,
        sampleImages = emptyList(),
        salesCount = "1,000",
        rating = "4.5",
        ratingCount = "12",
        favoritesCount = "88",
        reviewCount = "3",
        editions = listOf(DlsiteEdition(label = "完全版", price = "847円")),
        sections = emptyList(),
        tracks = emptyList(),
        description = "作品简介",
    )

    @Test
    fun `hero renders title, circle with follower count and series`() {
        compose.setContent {
            RavenTheme {
                DlsiteHero(detail = detail(), fallbackCoverUrl = "")
            }
        }

        compose.onNodeWithText("测试作品标题").assertIsDisplayed()
        compose.onNodeWithText("サークル名 · 1,234 关注").assertIsDisplayed()
        compose.onNodeWithText("系列 · 系列名").assertIsDisplayed()
    }

    @Test
    fun `hero hides circle and series when the work has neither`() {
        compose.setContent {
            RavenTheme {
                DlsiteHero(detail = detail(circle = null, circleFollowers = null, seriesName = null), fallbackCoverUrl = "")
            }
        }

        compose.onNodeWithText("测试作品标题").assertIsDisplayed()
        compose.onNodeWithText("系列 · 系列名").assertDoesNotExist()
    }

    @Test
    fun `stats row renders sales, rating, favourites and reviews`() {
        compose.setContent {
            RavenTheme {
                DlsiteStatsRow(detail = detail())
            }
        }

        compose.onNodeWithText("1,000").assertIsDisplayed()
        compose.onNodeWithText("★ 4.5").assertIsDisplayed()
        compose.onNodeWithText("评分 (12)").assertIsDisplayed()
        compose.onNodeWithText("88").assertIsDisplayed()
        compose.onNodeWithText("评论").assertIsDisplayed()
    }

    @Test
    fun `editions row joins label and price into one chip`() {
        compose.setContent {
            RavenTheme {
                DlsiteEditionsRow(editions = listOf(DlsiteEdition(label = "完全版", price = "847円")))
            }
        }

        compose.onNodeWithText("完全版 847円").assertIsDisplayed()
    }

    @Test
    fun `meta section lists release date, languages and creators`() {
        compose.setContent {
            RavenTheme {
                Column {
                    DlsiteMetaSection(detail = detail())
                }
            }
        }

        compose.onNodeWithText("作品信息").assertIsDisplayed()
        compose.onNodeWithText("发售日").assertIsDisplayed()
        compose.onNodeWithText("2024-01-01").assertIsDisplayed()
        compose.onNodeWithText("日本語 / 中文").assertIsDisplayed()
        compose.onNodeWithText("声優").assertIsDisplayed()
    }

    @Test
    fun `genres section renders the tag header and every genre`() {
        compose.setContent {
            RavenTheme {
                Column {
                    DlsiteGenres(genres = listOf("癒し", "ASMR"))
                }
            }
        }

        compose.onNodeWithText("标签").assertIsDisplayed()
        compose.onNodeWithText("癒し").assertIsDisplayed()
        compose.onNodeWithText("ASMR").assertIsDisplayed()
    }
}

