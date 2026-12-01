package com.raven.app

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.SiteId
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerTestTags
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.O)
class PlayerViewportAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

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
        val history: HistoryRepository = GlobalContext.get().get()
        val settings = runBlocking { preferences.currentSettings() }
        val site = SiteId.LOCAL
        val originalSite = runBlocking { preferences.observeSitePlaybackPreferences(site).first() }
        // A valid MP4 free box makes the SHA-256 unique, so teardown owns the imported library entry.
        val id = UUID.randomUUID()
        val freeBox = ByteBuffer.allocate(24).putInt(24).put("free".toByteArray(Charsets.US_ASCII))
            .putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()
        val book = instrumentation.context.assets.open("player-viewport.mp4").use { video ->
            SequenceInputStream(video, freeBox.inputStream()).use { stream ->
                runBlocking { importer.importVideoStream("Viewport test", "mp4", stream) }
            }
        }
        try {
            runBlocking {
                preferences.setAutoplayVideo(true)
                val effective = preferences.observeEffectivePlaybackPreferences(site).first()
                preferences.savePlaybackPreferences(effective.copy(siteId = site, autoFullscreen = true))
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
                preferences.setAutoplayVideo(settings.autoplayVideo)
                if (originalSite == null) preferences.resetSitePlaybackPreferences(site)
                else preferences.savePlaybackPreferences(originalSite)
                history.removeWatchProgress(site, book.id)
                importer.removeBook(book.id)
            }
        }
    }
}
