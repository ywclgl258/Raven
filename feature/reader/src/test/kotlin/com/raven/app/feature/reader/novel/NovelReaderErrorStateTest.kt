package com.raven.app.feature.reader.novel

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NovelReaderErrorStateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `missing chapter error offers directory action while keeping retry`() {
        var retries = 0
        var backs = 0
        var directories = 0
        compose.setContent {
            RavenTheme {
                NovelReaderErrorState(
                    uiState = NovelReaderUiState(
                        isLoading = false,
                        content = null,
                        chapterMissing = true,
                        errorMessage = NOVEL_CHAPTER_MISSING_MESSAGE,
                    ),
                    onRetry = { retries += 1 },
                    onBack = { backs += 1 },
                    onOpenDirectory = { directories += 1 },
                )
            }
        }

        compose.onNodeWithText(NOVEL_CHAPTER_MISSING_MESSAGE).assertIsDisplayed()
        compose.onNodeWithText("回目录").assertIsDisplayed().performClick()
        compose.onNodeWithTag("raven_error_retry").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(1, directories)
        assertEquals(1, retries)
        assertEquals(0, backs)
    }

    @Test
    fun `generic error keeps back action instead of directory action`() {
        var backs = 0
        var directories = 0
        compose.setContent {
            RavenTheme {
                NovelReaderErrorState(
                    uiState = NovelReaderUiState(
                        isLoading = false,
                        content = null,
                        chapterMissing = false,
                        errorMessage = "network timeout",
                    ),
                    onRetry = {},
                    onBack = { backs += 1 },
                    onOpenDirectory = { directories += 1 },
                )
            }
        }

        compose.onNodeWithText("返回").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(1, backs)
        assertEquals(0, directories)
    }
}
