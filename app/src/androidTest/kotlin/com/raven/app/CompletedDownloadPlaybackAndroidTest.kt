package com.raven.app

import android.Manifest
import android.view.KeyEvent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.feature.player.PlayerTestTags
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.koin.core.context.GlobalContext

class CompletedDownloadPlaybackAndroidTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dependencies = GlobalContext.get()

    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Test
    fun completedPosterMenuAndOfflinePlaybackRemainIndependent() {
        val marker = UUID.randomUUID().toString()
        val item = DownloadItem(
            id = "iwara:$marker:720p", siteId = SiteId.IWARA, mediaId = marker,
            url = "https://www.iwara.tv/video/$marker", title = "Offline playback fixture",
            coverUrl = "android.resource://android/${android.R.drawable.ic_media_play}",
            kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED, quality = "720p",
            updatedAt = System.currentTimeMillis(),
        )
        val rows = dependencies.get<DownloadStateRepository>()
        val caches = dependencies.get<DownloadCaches>()
        val preferences = dependencies.get<PreferencesRepository>()
        val controller = dependencies.get<PlayerSessionController>()
        val original = runBlocking { preferences.currentSettings() }
        val monitor = instrumentation.addMonitor(PlayerActivity::class.java.name, null, false)
        try {
            cacheVideo(item.id, caches)
            runBlocking {
                rows.upsert(item)
                preferences.privacy.setSiteIncognito(item.siteId, true)
                preferences.playback.setAutoplayVideo(true)
            }
            awaitTag("nav_library").performClick()
            compose.selectLibrarySection("离线下载")
            awaitTag("downloads_screen")
            awaitTag("nav_search").performClick()
            awaitTag("search_mode_cross")
            awaitTag("nav_library").performClick()
            awaitTag("downloads_screen")
            compose.selectDownloadLayout("downloads_waterfall_grid")
            val card = awaitTag("download_card_${item.id}")
            val more = compose.onNode(hasAnyAncestor(hasTestTag("download_card_${item.id}")) and hasContentDescription("更多选项"))
            more.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val cover = compose.onNode(hasContentDescription(item.title), useUnmergedTree = true).getUnclippedBoundsInRoot()
            val target = more.getUnclippedBoundsInRoot()
            val radius = 15.dp
            val discCenterX = (target.right + target.left) / 2
            val discCenterY = (target.bottom + target.top) / 2
            val endGap = minOf(cover.right - discCenterX, discCenterX - cover.left) - radius
            val bottomGap = cover.bottom - discCenterY - radius
            assertEquals("Visual end inset", 7f, endGap.value, 0.5f)
            assertEquals("Visual bottom inset", 7f, bottomGap.value, 0.5f)
            more.performTouchInput { click(Offset(right - 2.dp.toPx(), centerY)) }
            awaitTag("download_item_sheet").assertIsDisplayed()
            assertFalse(controller.state.value.isPlaying)
            pressSystemBackOnDialog()
            compose.waitUntil(10_000) { !compose.onNodeWithTag("download_item_sheet").isDisplayed() }
            card.performTouchInput { click() }
            awaitTag(PlayerTestTags.PLAYER_DETAIL_PANE)
            compose.waitUntil(15_000) {
                val state = controller.state.value
                check(state.errorMessage == null) { "Offline playback failed: ${state.errorMessage}" }
                state.isInitialized && state.isOffline
            }
            assertFalse("Offline downloads open paused on the detail page", controller.state.value.isPlaying)
            val playPause = compose.onNodeWithTag(PlayerTestTags.PLAYER_PLAY_PAUSE)
            if (!playPause.isDisplayed()) {
                compose.onNodeWithTag(PlayerTestTags.PLAYER_GESTURE_LAYER).performTouchInput { click() }
            }
            compose.waitUntil(5_000) { playPause.isDisplayed() }
            playPause.performClick()
            compose.waitUntil(20_000) {
                val state = controller.state.value
                check(state.errorMessage == null) { "Offline playback failed: ${state.errorMessage}" }
                state.isPlaying && state.videoHeight > 0 && onMain { controller.currentPositionMs() } >= 500L
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            awaitTag("downloads_screen")
            awaitTag("download_card_${item.id}").performClick()
            awaitTag(PlayerTestTags.PLAYER_DETAIL_PANE)
            compose.waitUntil(10_000L) { controller.state.value.offlineDownloadId == item.id }
            compose.onNodeWithTag(PlayerTestTags.PLAYER_ACTION_DOWNLOAD).performScrollTo().performClick()
            compose.onNodeWithText("删除离线下载").performClick()
            compose.onNodeWithText("确认删除").performClick()
            awaitTag("downloads_screen")
            assertFalse(caches.isCached(item.id))
            assertTrue(runBlocking { rows.getById(item.id) } == null)
        } finally {
            try {
                // The player checkpoints history on stop and on ViewModel clearance.
                monitor.lastActivity?.let { player ->
                    onMain { if (!player.isFinishing && !player.isDestroyed) player.finish() }
                    await("Player teardown before restoring history policy", 15_000) { onMain { player.isDestroyed } }
                }
            } finally {
                instrumentation.removeMonitor(monitor)
                runBlocking {
                    preferences.privacy.setSiteIncognito(item.siteId, item.siteId.value in original.incognitoSiteIds)
                    preferences.playback.setAutoplayVideo(original.autoplayVideo)
                    dependencies.get<HistoryRepository>().removeWatchProgress(item.siteId, item.mediaId)
                    rows.delete(item.id)
                }
                caches.removeDownload(item.id)
            }
        }
    }

    private fun awaitTag(tag: String) = compose.onNodeWithTag(tag).also { node ->
        val matches = compose.onAllNodesWithTag(tag)
        compose.waitUntil(15_000) {
            matches.fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1 && node.isDisplayed()
        }
    }

    private fun cacheVideo(key: String, caches: DownloadCaches) {
        val bytes = instrumentation.context.assets.open("player-viewport.mp4").use { it.readBytes() }
        val length = bytes.size.toLong()
        val cache = caches.downloadCache()
        val span = cache.startReadWrite(key, 0, length)
        try {
            val file = cache.startFile(key, 0, length)
            file.writeBytes(bytes)
            cache.commitFile(file, length)
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().apply {
                ContentMetadataMutations.setContentLength(this, length)
            })
        } finally {
            cache.releaseHoleSpan(span)
        }
        assertTrue(caches.isCached(key))
    }
}
