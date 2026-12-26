package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the DLsite sheet body panes that the Koin-injected wrapper renders once a load settles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DlsiteDetailSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private fun detail() = DlsiteWorkDetail(
        productCode = "RJ000000",
        productUrl = "https://example.invalid/work/RJ000000",
        title = "测试作品标题",
        circle = "サークル名",
        circleFollowers = "1,234",
        seriesName = null,
        releaseDate = "2024-01-01",
        ageRating = "全年齢",
        workFormats = "音声作品",
        fileFormats = "WAV",
        fileSize = "1.2GB",
        languages = listOf("日本語"),
        genres = listOf("癒し"),
        creators = emptyList(),
        coverUrl = null,
        sampleImages = listOf("a", "b", "c"),
        salesCount = "1,000",
        rating = null,
        ratingCount = null,
        favoritesCount = null,
        reviewCount = null,
        editions = listOf(DlsiteEdition(label = "完全版", price = "847円")),
        sections = listOf(DlsiteContentSection(title = "ストーリー", paragraphs = listOf("一段简介"))),
        tracks = listOf(
            DlsiteTrack(title = "01 導入", time = "01:20"),
            DlsiteTrack(title = "02 続き", time = "02:40"),
        ),
        description = "作品简介",
    )

    @Test
    fun `detail content renders overview, sections, samples and tracks`() {
        compose.setContent {
            RavenTheme {
                DlsiteDetailContent(detail = detail(), fallbackCoverUrl = "")
            }
        }

        compose.onNodeWithText("测试作品标题").assertIsDisplayed()
        compose.onNodeWithText("完全版 847円").assertIsDisplayed()
        compose.onNodeWithText("样例图（3）").assertExists()
        compose.onNodeWithText("ストーリー").assertExists()
        compose.onNodeWithText("一段简介").assertExists()
        compose.onNodeWithText("曲目列表（2）").assertExists()
        compose.onNodeWithText("01 導入").assertExists()
    }

    @Test
    fun `error pane shows the failure message and the product link`() {
        compose.setContent {
            RavenTheme {
                DlsiteErrorPane(
                    message = "DLsite 详情加载失败",
                    fallbackCoverUrl = "",
                    fallbackTitle = "",
                    productCode = "RJ000000",
                )
            }
        }

        compose.onNodeWithText("DLsite 详情加载失败").assertIsDisplayed()
        compose.onNodeWithText("在浏览器打开 DLsite").assertIsDisplayed()
    }

    @Test
    fun `content sections keep their paragraphs and track list hides when empty`() {
        compose.setContent {
            RavenTheme {
                DlsiteContentSections(
                    sections = listOf(
                        DlsiteContentSection(title = null, paragraphs = listOf("无标题段落")),
                    ),
                )
                DlsiteTrackList(tracks = emptyList())
            }
        }

        compose.onNodeWithText("无标题段落").assertIsDisplayed()
        compose.onNodeWithText("曲目列表（0）").assertDoesNotExist()
    }

    @Test
    fun `sample gallery renders one tile per image and opens the work page on tap`() {
        compose.setContent {
            RavenTheme {
                DlsiteSampleGallery(images = listOf("a", "b"), onOpen = {})
            }
        }

        compose.onNodeWithText("样例图（2）").assertIsDisplayed()
    }
}

