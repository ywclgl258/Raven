@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.net.Uri
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.sourceId
import com.raven.app.core.model.withSourceId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerTestTags
import java.io.File
import java.util.UUID
import java.util.concurrent.FutureTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.dsl.module

/** Test-only provider. The Activity, scrubber, selection panel, Media3 and cache paths are real. */
@RunWith(AndroidJUnit4::class)
class NativeSourceAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val controller: PlayerSessionController get() = GlobalContext.get().get()

    @Test
    fun javGuruSwitchesBetweenParsedHlsSourcesWithoutLosingPosition() {
        val page = JavGuruHlsFixture.PAGE
        val releaseLu = CompletableDeferred<Unit>()
        withPlayer(page, "42", 12_000L, { JavGuruHlsFixture(it, releaseLu).plugin() }) { provider ->
            val start = playing("SB", 640, 12_000)
            assertEquals(listOf("SB"), controller.state.value.availableStreams.map { it.sourceId }.distinct())
            releaseLu.complete(Unit)
            compose.waitUntil(5_000) { controller.state.value.availableStreams.any { it.sourceId == "LU" } }
            val beforeSwitch = playing("SB", 640, start)
            val quality = controller.state.value.currentStream?.quality
            select("LU", hasSourceStatuses = true)
            val switched = playing("LU", 608, beforeSwitch)
            assertEquals(quality, controller.state.value.currentStream?.quality)
            val source = requireNotNull(provider.videoSource)
            assertTrue(runBlocking { controller.refreshExpiredStream { source.refreshStreams(page) } })
            val refreshed = playing("LU", 608, switched)
            select("SB", hasSourceStatuses = true)
            playing("SB", 640, refreshed)
        }
    }

    @Test
    fun dragSwitchRotateUrlsAndReturn() = withPlayer(expireB = false) { provider ->
        val afterSeek = dragToMiddle()
        select("B")
        val onB = playing("B", 608, afterSeek)
        assertTrue(runBlocking { controller.refreshExpiredStream { provider.videoSource.refreshStreams(provider.page) } })
        val refreshed = playing("B", 608, onB)
        assertTrue(controller.state.value.currentStream?.url.orEmpty().endsWith("B-2.mp4"))
        select("A")
        playing("A", 640, refreshed)
    }

    @Test
    fun missingAddressTriggersAutomaticRecoveryOnSelectedSource() = withPlayer(expireB = true) {
        val afterSeek = dragToMiddle()
        select("B")
        playing("B", 608, afterSeek)
        assertTrue(controller.state.value.hasRefreshedExpiredStream)
        assertTrue(controller.state.value.currentStream?.url.orEmpty().endsWith("B-2.mp4"))
    }

    private fun dragToMiddle(): Long {
        playing("A", 640, 0)
        showControls()
        compose.onNodeWithTag(PlayerTestTags.PLAYER_SCRUBBER).performTouchInput {
            val start = Offset(width * .08f, centerY)
            val end = Offset(width * .50f, centerY)
            val steps = 20
            val stepMs = 500L / steps
            down(start)
            for (step in 1..steps) {
                advanceEventTime(stepMs)
                val fraction = step.toFloat() / steps
                moveTo(Offset(start.x + (end.x - start.x) * fraction, centerY))
            }
            // Settle pointer velocity past the 100 ms flick window before releasing.
            advanceEventTime(75L)
            moveTo(Offset(end.x - 0.5f, centerY))
            advanceEventTime(75L)
            moveTo(end)
            up()
        }
        val position = playing("A", 640, 40_000)
        assertTrue("Expected a seek near 45 seconds, got $position", position in 40_000..52_000)
        return position
    }

    private fun showControls() {
        val bar = compose.onNodeWithTag(PlayerTestTags.PLAYER_SCRUBBER)
        if (!bar.isDisplayed()) {
            compose.onNodeWithTag(PlayerTestTags.PLAYER_GESTURE_LAYER).performTouchInput { click() }
        }
        compose.waitUntil(5_000) { bar.isDisplayed() }
    }

    private fun select(id: String, hasSourceStatuses: Boolean = false) {
        showControls()
        compose.onNodeWithTag(PlayerTestTags.PLAYER_BOTTOM_QUALITY_PILL).performClick()
        val label = if (hasSourceStatuses) "$id · 可播放" else id
        val row = compose.onNodeWithText(label)
        compose.waitUntil(8_000) { row.isDisplayed() }
        compose.onAllNodesWithText("360p").assertCountEquals(1)
        compose.onAllNodesWithText("原站选源", substring = true)
            .assertCountEquals(if (hasSourceStatuses) 1 else 0)
        row.performClick()
    }

    private fun playing(id: String, width: Int, fromMs: Long): Long {
        var first = -1L
        var position = 0L
        compose.waitUntil(20_000) {
            onMain {
                val player = controller.currentPlayer() ?: return@onMain false
                if (controller.state.value.currentStream?.sourceId != id || !player.isPlaying ||
                    player.videoSize.width != width || player.videoSize.height != 360 ||
                    (player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) < 1
                ) return@onMain false
                position = player.currentPosition
                if (position < fromMs - 500) return@onMain false
                if (first < 0) first = position
                position >= first + 400
            }
        }
        val tolerance = if (fromMs == 40_000L) 12_000L else 5_000L
        assertTrue("Unexpected jump $fromMs -> $first", first <= fromMs + tolerance)
        Log.i("RavenSourceTest", "source=$id width=$width from=$fromMs first=$first advanced=$position")
        return position
    }

    private fun <T> onMain(read: () -> T): T = FutureTask(read).also { instrumentation.runOnMainSync(it) }.get()

    private fun withPlayer(expireB: Boolean, check: (Provider) -> Unit) {
        val id = UUID.randomUUID().toString()
        val page = "https://route.invalid/$id"
        withPlayer(page, id, 0L, { Provider(it, expireB, page, id) }, check)
    }

    private fun <P : SitePlugin> withPlayer(
        page: String,
        mediaId: String,
        startMs: Long,
        create: (File) -> P,
        check: (P) -> Unit,
    ) {
        val koin = GlobalContext.get()
        runBlocking { assertEquals(SiteStartup.READY, withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() }) }
        val original = koin.get<SiteRegistry>()
        val folder = File(app.cacheDir, "source-test-" + UUID.randomUUID())
        require(folder.mkdir())
        try {
            val plugin = create(folder)
            val registry = SiteRegistry(listOf(plugin))
            koin.loadModules(listOf(module { single { registry } }))
            val args = PlayerLaunchArgs(plugin.id, mediaId, page, autoplay = true, startPositionMs = startMs)
            ActivityScenario.launch<PlayerActivity>(args.toIntent(app, PlayerActivity::class.java)).use { check(plugin) }
        } finally {
            koin.loadModules(listOf(module { single { original } }))
            folder.deleteRecursively()
        }
    }

    private inner class Provider(folder: File, expireB: Boolean, val page: String, mediaId: String) : SitePlugin {
        override val descriptor = SiteDescriptor(SiteId.R34V, "Native test", primaryKind = MediaKind.VIDEO, defaultHost = "route.invalid")
        private val item = MediaItem(id, mediaId, page, MediaKind.VIDEO, "Native source test")
        private val external = ExternalPlayerLink("原站选源", page)
        private val streams = (1..2).map { version ->
            listOf("A", "B").map { key ->
                val file = File(folder, "$key-$version.mp4")
                if (!(expireB && key == "B" && version == 1)) {
                    instrumentation.context.assets.open("native-route-$key.mp4").use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                VideoStream("360p", "360p", Uri.fromFile(file).toString()).withSourceId(key)
            }
        }

        override val videoSource = object : VideoSource {
            override suspend fun loadVideoDetail(url: String) =
                VideoDetail(item, streams = streams.first(), externalPlayers = listOf(external))

            override suspend fun refreshStreams(url: String): List<VideoStream> {
                assertEquals(page, url)
                return streams.last()
            }
        }
    }
}
