package com.raven.app.feature.reader.novel

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PAGED_RTL fade/instant transitions must mirror `translationX`. Before the fix, the fade branch
 * derived the offset from the logical page delta, so a fade/instant swap slid the wrong way in
 * right-to-left reading order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class NovelPagedRtlTranslationTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content() = NovelChapterContent(
        siteId = SiteId("test"),
        novelId = "n1",
        chapterId = "c1",
        title = "第一章",
        url = "https://example.invalid/c1",
        blocks = listOf(
            NovelContentBlock.Paragraph("第一章正文内容示例".repeat(30)),
            NovelContentBlock.Paragraph("第二段正文内容示例".repeat(30)),
        ),
    )

    private fun palette() = NovelReaderPalette(
        canvas = RavenColors.Canvas,
        surface = RavenColors.Surface1,
        inkPrimary = RavenColors.InkPrimary,
        inkSecondary = RavenColors.InkSecondary,
        hairline = RavenColors.Hairline,
        swatch = RavenColors.Brand,
    )

    @Test
    fun `paged rtl fade renders the first page without throwing or mirroring text`() {
        val pager = NovelPagerControl(
            initialBlockIndex = 0,
            pageStepEvents = MutableSharedFlow(),
            pageJumpEvents = MutableSharedFlow(),
            pageAnimation = NovelPageAnimation.FADE,
        )
        val actions = NovelPagedActions(
            onToggleChrome = {},
            onProgressChanged = { _, _, _, _ -> },
            onOpenImage = {},
            onPrevChapter = {},
            onNextChapter = {},
        )
        compose.setContent {
            RavenTheme {
                NovelPagedContentView(
                    content = content(),
                    typography = NovelTypographySettings(
                        readingDirection = NovelReadingDirection.PAGED_RTL,
                        fontSizeSp = 18,
                        lineHeight = 1.6f,
                    ),
                    palette = palette(),
                    annotationState = NovelAnnotationState(emptyList(), null, null),
                    pager = pager,
                    actions = actions,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("第一章").assertExists()
        // In PAGED_RTL the next page (index 1) sits to the LEFT of the settled page (negative x);
        // an LTR page sits to the right.
        val offset = resolveNovelPageOffset(currentPage = 0, pageIndex = 1, currentPageOffsetFraction = 0f)
        assertEquals(-1f, offset, 0.001f)
        assertEquals(360f, resolveNovelPageTranslationX(offset, widthPx = 360f, rtl = true), 0.001f)
        assertEquals(-360f, resolveNovelPageTranslationX(offset, widthPx = 360f, rtl = false), 0.001f)
    }
}
