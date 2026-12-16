package com.raven.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.feature.settings.RavenReleaseAsset
import com.raven.app.feature.settings.RavenReleaseInfo
import com.raven.app.feature.settings.ReleaseHighlights
import com.raven.app.feature.settings.ReleaseHistory
import com.raven.app.feature.settings.StartupUpdateDialog
import com.raven.app.feature.settings.StartupUpdateState
import com.raven.app.feature.settings.UpdateDownloadProgress
import com.raven.app.feature.settings.UpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupUpdateDialogAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun scrollsThroughVersionsWithDownloadAndCancelAlwaysWithinReach() {
        val state = mutableStateOf<StartupUpdateState?>(sample)
        var downloads = 0
        compose.setContent {
            RavenTheme {
                state.value?.let { current ->
                    StartupUpdateDialog(
                        state = current,
                        onDownload = {
                            downloads++
                            state.value = current.copy(
                                update = current.update.copy(isDownloading = true, downloadProgress = UpdateDownloadProgress(512, 1024)),
                            )
                        },
                        onRetryHistory = {},
                        onDismiss = { state.value = null },
                    )
                }
            }
        }
        compose.onNodeWithText("新版本已准备好").assertIsDisplayed()
        compose.onNodeWithText("v1.1.13").assertIsDisplayed()
        compose.onNodeWithText("看详情").performClick()
        compose.onNodeWithText("新增番剧分类，支持按频道浏览。可在站点切换器里选择番剧。").assertIsDisplayed()
        compose.onNodeWithText("看摘要").performClick()
        compose.onNodeWithText("新增番剧分类，支持按频道浏览。").assertIsDisplayed()
        compose.onNodeWithTag("startup_update_history").performScrollToNode(hasText("v1.1.7"))
        compose.onNodeWithText("v1.1.7").assertIsDisplayed()
        compose.onNodeWithText("下载并安装").assertIsDisplayed().performClick()
        compose.onNodeWithTag("startup_update_install").assertIsNotEnabled()
        compose.onNodeWithText("取消下载").assertIsDisplayed().performClick()
        compose.onNodeWithText("新版本已准备好").assertDoesNotExist()
        assertEquals(1, downloads)
    }

    @Test
    fun missingHistoryAndFailedDownloadHaveIndependentRetries() {
        var retries = 0
        var downloads = 0
        var dismissed = false
        val state = sample.copy(
            update = sample.update.copy(downloadError = "签名验证失败"),
            history = ReleaseHistory(listOf(ReleaseHighlights("v1.1.13", emptyList())), complete = false),
        )
        compose.setContent {
            RavenTheme {
                StartupUpdateDialog(
                    state = state,
                    onDownload = { downloads++ },
                    onRetryHistory = { retries++ },
                    onDismiss = { dismissed = true },
                )
            }
        }
        compose.onNodeWithText("此版本未提供更新说明").assertIsDisplayed()
        compose.onNodeWithText("部分更新记录未加载，点此重试").performClick()
        compose.onNodeWithText("签名验证失败").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("稍后再说").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            assertEquals(1, downloads)
            assertEquals(true, dismissed)
        }
    }

    private val sample = StartupUpdateState(
        currentVersion = "1.1.6",
        update = UpdateUiState.Available(
            RavenReleaseInfo(
                releaseId = 1,
                tagName = "v1.1.13",
                title = "渡鸦",
                releaseNotes = "",
                htmlUrl = "",
                asset = RavenReleaseAsset(1, 2, "raven.apk", 8_800_000L, "", null),
            ),
        ),
        history = ReleaseHistory(
            listOf(
                ReleaseHighlights("v1.1.13", listOf("新增番剧分类，支持按频道浏览。可在站点切换器里选择番剧。", "播放器支持选择线路和集数。")),
                ReleaseHighlights("v1.1.12", listOf("漫画目录支持跳章，输入序号后可以先核对章节标题。")),
                ReleaseHighlights("v1.1.11", listOf("放大作品封面，增加彩色标签。", "修复登录页不显示验证框的问题。")),
                ReleaseHighlights("v1.1.10", listOf("支持按站点调整阅读菜单。")),
                ReleaseHighlights("v1.1.9", listOf("新增单话评论。")),
                ReleaseHighlights("v1.1.8", listOf("调整阅读器工具栏。")),
                ReleaseHighlights("v1.1.7", listOf("优化加载速度。")),
            ),
            complete = true,
        ),
        loadingHistory = false,
    )
}
