@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.graphics.Rect
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.view.descendants
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountReadPlugin.Companion.baseClassLoader
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerTestTags
import dalvik.system.DexClassLoader
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** The real activity is visible and audible. Only run on a device reserved for this test. */
@RunWith(AndroidJUnit4::class)
class LeakGalleryScreenAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val args = InstrumentationRegistry.getArguments()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
    private val session by lazy { GlobalContext.get().get<PlayerSessionController>() }
    private val main = Handler(Looper.getMainLooper())
    private var started = 0L
    private var underruns = 0
    private var buffering = 0
    private lateinit var decor: ViewGroup
    private val events = object : AnalyticsListener {
        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long,
        ) {
            underruns++
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            if (state == Player.STATE_BUFFERING) buffering++
        }
    }

    @Test
    fun visiblePlaybackAndScrubbing() {
        assumeTrue(args.getString("ravenVisiblePlayback") == "true")
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 26)
        started = now()
        val seconds = args.getString("ravenPlaySeconds", "600").toInt().coerceIn(10, 900)
        openPlaybackTestLauncher()
        report("launcher")
        val launch = runBlocking { selectVideo() }
        val intent = launch.toIntent(app, PlayerActivity::class.java)
        report("launch")
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            scenario.onActivity { decor = it.window.decorView as ViewGroup }
            report("activity")
            try {
                runBlocking {
                    val first = await("start") { it.position > 0 }
                    check(session.state.value.mediaId == launch.mediaId)
                    onMain { session.currentPlayer()?.addAnalyticsListener(events) }
                    val playing = await("playing") { it.position > first.position + 3_000 }
                    drag(.08f, .50f, playing)
                    val seek = drag(.50f, .04f, playing)
                    monitor(seek, minOf(seconds * 1_000L, seek.duration - seek.position - 5_000))
                }
            } finally {
                onMain {
                    session.currentPlayer()?.apply {
                        removeAnalyticsListener(events)
                        pause()
                    }
                }
            }
        }
        report("closed")
    }

    private suspend fun selectVideo(): PlayerLaunchArgs {
        val koin = GlobalContext.get()
        val state = withTimeout(45_000L) { koin.get<SiteBootstrap>().state.first { it != SiteStartup.LOADING } }
        check(state == SiteStartup.READY)
        val registry = koin.get<SiteRegistry>()
        val site = registry.require(SiteId.LEAKGALLERY)
        check(site.baseClassLoader is DexClassLoader && site in registry.builtIns)
        report("ready sites=${registry.size}")
        val home = requireNotNull(site.feedSource).loadHome()
        val videos = home.primaryFeedPage?.items.orEmpty().filter { (it.durationSeconds ?: 0) >= 340 }
            .sortedBy { abs((it.durationSeconds ?: 0) - 680) }
        val item = videos[args.getString("ravenSample", "0").toInt()]
        report("feed eligible=${videos.size} durationSec=${item.durationSeconds}")
        return PlayerLaunchArgs(site.id, item.id, item.url, autoplay = true, startPositionMs = 0L)
    }

    private suspend fun drag(from: Float, to: Float, sample: Sample): Sample {
        val bar = compose.onNodeWithTag(PlayerTestTags.PLAYER_SCRUBBER)
        if (!bar.isDisplayed()) {
            compose.onNodeWithTag(PlayerTestTags.PLAYER_GESTURE_LAYER).performTouchInput { click() }
        }
        compose.waitUntil(5_000) { bar.isDisplayed() }
        val target = (sample.duration * to).toLong()
        report("drag target=$target")
        bar.performTouchInput { swipe(Offset(width * from, centerY), Offset(width * to, centerY), 650) }
        val reached = await("landed") { abs(it.position - target) < 4_000 }
        return await("resumed") { it.position >= reached.position + 2_500 && it.frames > reached.frames }
    }

    private suspend fun await(name: String, condition: (Sample) -> Boolean): Sample {
        val limit = now() + 60_000
        var next = now() + 4_000
        while (now() < limit) {
            compose.waitForIdle()
            val sample = snapshot()
            if (sample != null && sample.visible && sample.playing && sample.frames > 0 && condition(sample)) {
                report("$name $sample")
                return sample
            }
            if (now() >= next) {
                report("wait=$name error=${session.state.value.errorCode} $sample")
                next += 5_000
            }
            delay(150)
        }
        error("Timed out waiting for $name")
    }

    private suspend fun monitor(initial: Sample, length: Long) {
        require(length >= 10_000)
        val start = now()
        val baseline = buffering
        var previous = initial
        var lastChange = start
        var longest = 0L
        var next = start + 15_000
        report("monitor length=$length")
        while (now() - start < length) {
            delay(500)
            compose.waitForIdle()
            val sample = requireNotNull(snapshot())
            val gap = now() - lastChange
            longest = maxOf(longest, gap)
            if (sample.timestamp != previous.timestamp && sample.frames > previous.frames) lastChange = now()
            if (now() >= next || now() - start >= length) {
                report("tick elapsed=${now() - start} maxGap=$longest stalls=${buffering - baseline} $sample")
                next += 15_000
            }
            check(sample.visible && gap < 20_000) { "Video not advancing or obscured" }
            previous = sample
        }
        check(previous.position - initial.position >= length * .95)
        check(previous.audioBuffers > initial.audioBuffers && previous.audible)
        check(previous.frames > initial.frames && previous.timestamp != initial.timestamp)
    }

    private data class Sample(
        val position: Long, val duration: Long, val playing: Boolean, val state: Int, val visible: Boolean,
        val attached: Boolean, val ready: Boolean, val timestamp: Long, val size: String, val frames: Int, val drops: Int, val audioBuffers: Int,
        val audible: Boolean, val sampleRate: Int, val underruns: Int, val recovery: Long,
    )

    private fun snapshot(): Sample? = onMain {
        val player = session.currentPlayer() ?: return@onMain null
        val host = decor.descendants.filterIsInstance<PlayerView>().firstOrNull { it.isShown }
        val view = host?.videoSurfaceView as? TextureView
        val visible = view != null && view.isAvailable && view.isShown && view.alpha > 0 && view.getGlobalVisibleRect(Rect()) && decor.hasWindowFocus()
        val size = player.videoSize
        val video = player.videoDecoderCounters
        Sample(
            player.currentPosition, player.duration, player.isPlaying, player.playbackState, visible,
            host?.player === player, session.state.value.isVideoFrameReady, view?.surfaceTexture?.timestamp ?: -1L, "${size.width}x${size.height}",
            video?.renderedOutputBufferCount ?: 0, video?.droppedBufferCount ?: 0,
            player.audioDecoderCounters?.renderedOutputBufferCount ?: 0,
            player.volume > 0 && audio.isMusicActive && !audio.isStreamMute(AudioManager.STREAM_MUSIC),
            player.audioFormat?.sampleRate ?: 0, underruns, session.state.value.videoRecoveryGeneration,
        )
    }

    private fun <T> onMain(read: () -> T): T {
        val task = FutureTask(read)
        main.post(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (error: TimeoutException) {
            report("mainBlocked " + main.looper.thread.stackTrace.take(18).joinToString(" "))
            throw error
        }
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun report(text: String) {
        Log.i("RavenScreenTest", "t=${now() - started} $text")
    }
}

// Some tablets reject PlayerActivity starts until the launcher has brought the app to the foreground.
internal fun openPlaybackTestLauncher() {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val component = requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)?.component)
    check(component.packageName == app.packageName)
    val shell = InstrumentationRegistry.getInstrumentation().uiAutomation
    val result = shell.executeShellCommand("am start -W -n ${component.flattenToString()}")
    val status = ParcelFileDescriptor.AutoCloseInputStream(result).bufferedReader().use { it.readText() }
    check("Status: ok" in status) { "Launcher failed" }
}
