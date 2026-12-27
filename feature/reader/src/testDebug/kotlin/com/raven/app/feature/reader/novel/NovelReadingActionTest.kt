package com.raven.app.feature.reader.novel

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class NovelReadingActionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun offlineBookCanBeRemovedWithoutClearingChapterCache() {
        val item = MediaItem(SiteId.COPYNOVEL, "book", "", MediaKind.NOVEL, "夜行列车")
        val book = NovelDetail(item, volumes = emptyList())
        val row = DownloadItem(
            "novel", item.siteId, item.id, "", item.title,
            kind = DownloadKind.NOVEL, status = DownloadStatus.COMPLETED,
        )
        val state = NovelDetailUiState(isLoading = false, detail = book, offlineOnly = true, completedDownload = row)
        val removed = mutableListOf<DownloadItem>()
        val actions = NovelDetailActions(
            onOpenChapter = {}, onCoverClick = {}, onOpenBrowser = {},
            onAuthorClick = null, onTagClick = null, onToggleFavorite = {}, onToggleOrder = {},
            onCacheAll = {}, onCancelCaching = {}, onClearCache = { error("Unrelated cache") },
            onDeleteDownload = { removed += it }, onCacheVolume = {}, onEnsureVolumeLoaded = {},
        )
        compose.setContent {
            RavenTheme(reduceMotion = true) { NovelDetailOverview(book, state, actions) {} }
        }
        compose.onNodeWithText("已下载").performClick()
        compose.onNodeWithText("删除离线下载").performClick()
        compose.onNodeWithText("确认删除").performClick()
        assertEquals(listOf(row), removed)
    }

    @Test
    fun lazyCatalogCanBeRetriedAndThenOpensItsFirstChapter() {
        val volume = NovelVolume("上卷", id = "v1", lazyChapters = true, detailUrl = "volume")
        val detail = NovelDetail(MediaItem(SiteId.COPYNOVEL, "book", "", MediaKind.NOVEL, "夜行列车"), volumes = listOf(volume))
        val state = mutableStateOf(NovelDetailUiState(isLoading = false, detail = detail, loadingVolumeIds = setOf(volume.id)))
        val chapter = NovelChapterRef("first", "序章", "chapter")
        val requests = mutableListOf<Int>()
        val opened = mutableListOf<NovelChapterRef>()
        val actions = NovelDetailActions(
            onOpenChapter = { opened += it }, onCoverClick = {}, onOpenBrowser = {},
            onAuthorClick = null, onTagClick = null, onToggleFavorite = {}, onToggleOrder = {},
            onCacheAll = {}, onCancelCaching = {}, onClearCache = {}, onDeleteDownload = {}, onCacheVolume = {},
            onEnsureVolumeLoaded = { requests += it },
        )
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                val current = state.value
                NovelDetailOverview(requireNotNull(current.detail), current, actions) {}
            }
        }
        compose.onNodeWithTag("novel_catalog_action").assertIsNotEnabled()
        compose.runOnIdle {
            state.value = state.value.copy(loadingVolumeIds = emptySet(), volumeErrors = mapOf(volume.id to "暂未加载"))
        }
        compose.onNodeWithText("重新加载目录").performClick()
        compose.runOnIdle {
            assertEquals(listOf(0), requests)
            val loaded = detail.copy(volumes = listOf(volume.copy(chapters = listOf(chapter))))
            state.value = state.value.copy(detail = loaded, volumeErrors = emptyMap())
        }
        compose.onNodeWithTag("novel_read_action").performClick()
        compose.runOnIdle { assertEquals(listOf(chapter), opened) }
    }
}
