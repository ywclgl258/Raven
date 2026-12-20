package com.raven.app

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerTestTags
import java.io.File
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.O)
class PlayerViewportAndroidTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: TestRule = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)).around(compose)
    } else {
        compose
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val controller: PlayerSessionController get() = GlobalContext.get().get()

    @Test
    fun autoplayKeepsDetailsVisibleAcrossRotationAndPlaysInPip() {
        assumeTrue(app.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
        withLocalPlayer { activity ->
            // Advance the Compose test clock while the Media3 AndroidView attaches its output surface.
            compose.waitUntil(20_000L) {
                val engine = controller.state.value
                check(engine.errorMessage == null) { "Local playback failed: ${engine.errorMessage}" }
                engine.isPlaying && engine.videoWidth > engine.videoHeight && engine.videoHeight > 0 &&
                    onMain { controller.currentPositionMs() >= 500L }
            }
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, onMain { activity.requestedOrientation })
            awaitDetailPane()

            rotate(activity, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            rotate(activity, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            if (!hasTag(PlayerTestTags.PLAYER_PIP_BUTTON)) {
                compose.onNodeWithTag(PlayerTestTags.PLAYER_GESTURE_LAYER).performTouchInput { click() }
            }
            compose.waitUntil(5_000L) { hasTag(PlayerTestTags.PLAYER_PIP_BUTTON) }
            compose.onNodeWithTag(PlayerTestTags.PLAYER_PIP_BUTTON).performClick()
            await("Android did not put PlayerActivity into picture-in-picture", 10_000L) {
                onMain { activity.isInPictureInPictureMode }
            }
            val pipPosition = onMain { controller.currentPositionMs() }
            await("Playback must advance in picture-in-picture", 8_000L) {
                onMain { controller.currentPositionMs() >= pipPosition + 1_000L }
            }
        }
    }

    @Test
    fun visibleTransportSeeksWhilePausedWithoutLeavingDetails() = withLocalPlayer { _ ->
        compose.waitUntil(20_000) {
            controller.state.value.isPlaying && hasTag(PlayerTestTags.PLAYER_SEEK_FORWARD)
        }
        fun tap(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().performTouchInput { click() }

        tap(PlayerTestTags.PLAYER_PLAY_PAUSE)
        compose.waitUntil(5_000) { !controller.state.value.isPlaying }
        val before = onMain { controller.currentPositionMs() }
        fun seek(tag: String, target: Long) {
            tap(tag)
            compose.waitUntil(5_000) { !controller.state.value.isBuffering }
            val landed = onMain { controller.currentPositionMs() }
            check(kotlin.math.abs(landed - target) < 500) { "$tag expected $target ms, got $landed ms" }
        }
        seek(PlayerTestTags.PLAYER_SEEK_FORWARD, before + 10_000)
        seek(PlayerTestTags.PLAYER_SEEK_BACK, before)
        awaitDetailPane()
        check(!controller.state.value.isPlaying)
        if (app.resources.configuration.screenWidthDp >= 600) {
            tap(PlayerTestTags.PLAYER_TIMELINE_BOOKMARK)
            compose.waitUntil(5_000) { hasTag(PlayerTestTags.PLAYER_BOOKMARK_SHEET) }
            pressSystemBackOnDialog()
            compose.waitUntil(5_000) { !hasTag(PlayerTestTags.PLAYER_BOOKMARK_SHEET) }
            awaitDetailPane()
        }
        tap(PlayerTestTags.PLAYER_PLAY_PAUSE)
        compose.waitUntil(5_000) { controller.state.value.isPlaying }
    }

    @Test
    fun missingVideoOpensLocalImportAndBackReturnsToHistory() = withMissingHistoryVideo { scenario, item, _ ->
        lateinit var originalHost: MainActivity
        scenario.onActivity { originalHost = it }
        val restoreFromLibrary = compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY)
        compose.waitUntil(10_000L) { restoreFromLibrary.isDisplayed() }
        restoreFromLibrary.performTouchInput { click() }

        val importVideo = compose.onNodeWithTag("local_import_video_button")
        compose.waitUntil(10_000L) { importVideo.isDisplayed() }
        scenario.onActivity { assertSame(originalHost, it) }
        compose.onNodeWithTag(PlayerTestTags.PLAYER_SCREEN).assertDoesNotExist()
        compose.onNodeWithTag("library_hub_back_button").assertIsDisplayed().performClick()
        compose.waitUntil(10_000L) { compose.onNodeWithTag("history_screen").isDisplayed() }
        compose.onNodeWithText(item.title).assertIsDisplayed()
    }

    @Test
    fun missingVideoCanPlayAfterRestoringTheFileAndRetrying() = withMissingHistoryVideo { _, item, restore ->
        val retry = compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_RETRY)
        compose.waitUntil(10_000L) { retry.isDisplayed() }
        compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY).assertIsDisplayed()
        restore()
        retry.performTouchInput { click() }

        compose.waitUntil(20_000L) {
            val engine = controller.state.value
            engine.isVideoFrameReady && engine.isLocal && engine.mediaId == item.id && engine.errorMessage == null
        }
        compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY).assertDoesNotExist()
    }

    @Test
    fun onlineLoadFailureKeepsRetryAndExternalPlayback() {
        val args = PlayerLaunchArgs(
            SiteId.of("player-retry-fixture"), "unavailable", "https://example.invalid/video", startPositionMs = 3_000L,
        )
        ActivityScenario.launch<PlayerActivity>(args.toIntent(app, PlayerActivity::class.java)).use { scenario ->
            val retry = compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_RETRY)
            compose.waitUntil(10_000L) { retry.isDisplayed() }
            lateinit var activity: PlayerActivity
            scenario.onActivity { activity = it }
            assertEquals(args.startPositionMs, onMain { activity.activeLaunchArgs?.startPositionMs })
            compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY).assertDoesNotExist()
            compose.onNodeWithText("站外播放").assertIsDisplayed()
            retry.performTouchInput { click() }
            compose.waitUntil(10_000L) { retry.isDisplayed() && onMain { activity.activeLaunchArgs?.startPositionMs == null } }
        }
    }

    private fun rotate(activity: PlayerActivity, request: Int, expectedConfiguration: Int) {
        val before = onMain { controller.currentPositionMs() }
        onMain { activity.requestedOrientation = request }
        await("PlayerActivity did not rotate", 8_000L) {
            onMain { activity.resources.configuration.orientation == expectedConfiguration }
        }
        awaitDetailPane()
        await("Playback stalled or restarted after rotation", 8_000L) {
            onMain { controller.currentPositionMs() >= before + 250L }
        }
    }

    private fun awaitDetailPane() = compose.waitUntil(10_000L) { hasTag(PlayerTestTags.PLAYER_DETAIL_PANE) }

    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun withLocalPlayer(assertions: (PlayerActivity) -> Unit) {
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val preferences: PreferencesRepository = GlobalContext.get().get()
        val settings = runBlocking { preferences.currentSettings() }
        val site = SiteId.LOCAL
        val originalSite = runBlocking { preferences.playback.observeSitePlaybackPreferences(site).first() }
        withImportedVideo("Viewport test") { book ->
            try {
                runBlocking {
                    preferences.playback.setAutoplayVideo(true)
                    val effective = preferences.playback.observeEffectivePlaybackPreferences(site).first()
                    preferences.playback.savePlaybackPreferences(effective.copy(siteId = site, autoFullscreen = true, seekStepSeconds = 10))
                }
                val item = importer.toMediaItem(book)
                val args = PlayerLaunchArgs(site, item.id, item.url, item.title, autoplay = true, offlineOnly = true)
                ActivityScenario.launch<PlayerActivity>(args.toIntent(app, PlayerActivity::class.java)).use { scenario ->
                    lateinit var activity: PlayerActivity
                    scenario.onActivity { activity = it }
                    assertions(activity)
                }
            } finally {
                runBlocking {
                    preferences.playback.setAutoplayVideo(settings.autoplayVideo)
                    if (originalSite == null) preferences.playback.resetSitePlaybackPreferences(site)
                    else preferences.playback.savePlaybackPreferences(originalSite)
                }
            }
        }
    }

    private fun withMissingHistoryVideo(
        assertions: (ActivityScenario<MainActivity>, MediaItem, restore: () -> Unit) -> Unit,
    ) = withImportedVideo("Missing video ${UUID.randomUUID().toString().take(8)}") { book ->
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val history: HistoryRepository = GlobalContext.get().get()
        val item = importer.toMediaItem(book)
        val file = requireNotNull(importer.getVideoFile(book.id))
        val backup = File(file.parentFile, "${file.name}.test-backup")
        check(file.renameTo(backup)) { "Could not move the test video" }
        val progress = WatchProgress(
            siteId = item.siteId, mediaId = item.id, url = item.url, title = item.title,
            positionMs = 3_000L, durationMs = 90_000L, updatedAt = System.currentTimeMillis(),
        )
        runBlocking { history.saveWatchProgress(progress) }
        val monitor = instrumentation.addMonitor(PlayerActivity::class.java.name, null, false)
        try {
            val main = MainActivityIntentContract.createNavigateIntent(app, RavenRoute.History)
            ActivityScenario.launch<MainActivity>(main).use { scenario ->
                val entry = compose.onNodeWithText(item.title)
                compose.waitUntil(15_000L) { entry.isDisplayed() }
                entry.performClick()
                assertions(scenario, item) { check(backup.renameTo(file)) { "Could not restore the test video" } }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            (monitor.lastActivity as? PlayerActivity)?.let { player ->
                onMain { if (!player.isFinishing && !player.isDestroyed) player.finish() }
                await("Player teardown before removing test history", 10_000L) { onMain { player.isDestroyed } }
            }
        }
    }

    private fun withImportedVideo(title: String, assertions: (LocalBook) -> Unit) {
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val history: HistoryRepository = GlobalContext.get().get()
        // A valid MP4 free box makes the SHA-256 unique, so teardown owns the imported library entry.
        val id = UUID.randomUUID()
        val freeBox = ByteBuffer.allocate(24).putInt(24).put("free".toByteArray(Charsets.US_ASCII))
            .putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()
        val book = instrumentation.context.assets.open("player-viewport.mp4").use { video ->
            SequenceInputStream(video, freeBox.inputStream()).use { stream ->
                runBlocking { importer.importVideoStream(title, "mp4", stream) }
            }
        }
        try {
            assertions(book)
        } finally {
            runBlocking {
                history.removeWatchProgress(SiteId.LOCAL, book.id)
                importer.removeBook(book.id)
            }
        }
    }
}
