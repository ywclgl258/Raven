package com.raven.app.feature.player

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h320dp-night-xhdpi")
class HanimePlayerOriginTest {
    @get:Rule val compose = createComposeRule()
    private val site = SiteId.HANIME1
    private val sessions = InMemorySiteSessionStore()
    private val harness = PlayerTestHarness(UnconfinedTestDispatcher())
    private val card = sampleVideoItem(site, "123", title = "星空之旅 · 第一集")
    private val related = sampleVideoItem(site, "234")
    private val plugin = FakeVideoSitePlugin(
        sampleVideoDescriptor(site, "Hanime1").copy(
            sections = listOf(SiteSectionSpec("saves", "稍后再看", requiresAuth = true, accountList = SiteAccountList.WATCH_LATER)),
        ),
        detailHandler = { url -> VideoDetail(if (url == card.url) card else related, streams = sampleStreams()) },
    )

    @Test
    @Config(qualifiers = "w412dp-h600dp-night-xhdpi")
    fun pickerUsesLocalNameAndChangesOnlyTheLocalShelf() {
        val vm = harness.createViewModel(SiteRegistry(listOf(plugin)), PlayerLaunchArgs.fromMediaItem(card), sessions)
        val overlay = PlayerOverlayState()
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val ui by vm.uiState.collectAsState()
                PlayerShelfPickerDestination(playerModalActions(vm), ui, overlay)
            }
        }
        val local = compose.onNodeWithText("本地稍后看").assertIsDisplayed()
        compose.waitForIdle()
        val sheet = compose.onNodeWithTag("raven_shelf_picker_sheet").assertIsDisplayed().fetchSemanticsNode()
        val image = compose.runOnIdle {
            val window = (sheet.root as ViewRootForTest).view.drawToBitmap()
            val height = sheet.size.height
            Bitmap.createBitmap(window, 0, window.height - height, window.width, height)
        }
        val file = File("build/outputs/hanime-origin/player-picker.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        local.performClick()
        compose.runOnIdle {
            assertTrue(vm.uiState.value.inWatchLater)
            assertEquals(listOf(card.url), plugin.detailRequests)
            assertTrue(plugin.refreshRequests.isEmpty())
        }
    }

    @Test
    fun sourceDoesNotSelectLocalActionAndNeverFollowsRelatedMediaOrLogout() {
        sessions.saveSecret(site, "fixture", "synthetic")
        val args = PlayerLaunchArgs.fromMediaItem(card).fromAccountWatchLater(sessions.authEpoch(site))
        val vm = harness.createViewModel(SiteRegistry(listOf(plugin)), args, sessions)
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val ui by vm.uiState.collectAsState()
                val colors = LocalRavenColors.current
                LazyColumn(Modifier.fillMaxSize().background(colors.canvas)) {
                    playerDetailMetadata(ui, {}, colors)
                    item {
                        PlayerActionStrip(ui, vm::toggleWatchLater, {}, {}, {}, {}, {}, Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
        val source = compose.onNodeWithText("来自 Hanime1 原站稍后再看", substring = true)
        source.assertIsDisplayed()
        compose.onNodeWithText("本地稍后看").assertIsDisplayed()
        compose.runOnIdle { assertFalse(vm.uiState.value.inWatchLater) }
        compose.onNodeWithTag(PlayerTestTags.PLAYER_ACTION_WATCH_LATER).performClick()
        compose.runOnIdle {
            assertTrue(vm.uiState.value.inWatchLater)
            assertEquals(listOf(card.url), plugin.detailRequests)
            assertTrue(plugin.refreshRequests.isEmpty())
            val keys = runBlocking { harness.shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID).first() }
            assertEquals(setOf(card.compositeKey), keys)
        }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val file = File("build/outputs/hanime-origin/local.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.runOnIdle { vm.selectRelatedVideo(related) }
        source.assertDoesNotExist()
        compose.runOnIdle { vm.open(PlayerLaunchArgs.fromMediaItem(card)) }
        source.assertDoesNotExist()
        compose.runOnIdle { vm.open(args) }
        source.assertIsDisplayed()
        compose.runOnIdle { sessions.clearSite(site) }
        source.assertDoesNotExist()
        compose.runOnIdle { assertTrue(vm.uiState.value.inWatchLater) }
    }
}
