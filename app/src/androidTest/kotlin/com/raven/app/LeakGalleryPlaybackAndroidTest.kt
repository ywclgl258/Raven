@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.media.playback.OnlineMediaRequest
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.AccountReadPlugin.Companion.baseClassLoader
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import dalvik.system.DexClassLoader
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Explicit opt-in only. Exercise Raven's player without displaying or saving media. */
@RunWith(AndroidJUnit4::class)
class LeakGalleryPlaybackAndroidTest {
    @Test
    fun publicVideosPlayAndSeekFromInstalledBase() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ravenLivePlayback") == "true")
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 26)
        openPlaybackTestLauncher()
        runBlocking {
            val koin = GlobalContext.get()
            val state = withTimeout(45_000) { koin.get<SiteBootstrap>().state.first { it != SiteStartup.LOADING } }
            check(state == SiteStartup.READY) { "startup=$state" }
            val registry = koin.get<SiteRegistry>()
            check(registry.builtIns.map { it.id } == SiteId.ALL_LIVE + SiteId.FROZEN)
            val site = registry.require(SiteId.LEAKGALLERY)
            val loader = site.baseClassLoader
            report("base=${BuildConfig.SITE_BASE_SHA256} sites=${registry.size} loader=${loader?.javaClass?.simpleName}")
            val overlays = registry.builtIns.filter { registry.get(it.id) !== it }.map { it.id.value }
            report("overlays=$overlays")
            check(loader is DexClassLoader && registry.builtIns.all { it.baseClassLoader === loader })
            check(registry.builtIns.single { it.id == site.id } === site)
            val feed = requireNotNull(site.feedSource).loadHome()
            val samples = feed.primaryFeedPage?.items.orEmpty().filter { (it.durationSeconds ?: 0) >= 20 }.take(2)
            report("feed=${feed.primaryFeedPage?.items?.size} samples=${samples.size}")
            check(samples.size == 2)
            samples.forEachIndexed { index, item ->
                val detail = requireNotNull(site.videoSource).loadVideoDetail(item.url)
                check(detail.item.id == item.id && detail.item.url == item.url)
                report("sample=${index + 1} sameItem=true listing=${detail.streams.first().label == "公开列表"}")
                playAndSeek(koin.get(), detail)
            }

            val item = samples.first()
            val card = site.afterChallenge(item.url, koin.get())
            check(card.item.id == item.id && card.item.url == item.url && card.streams.single().label == "公开列表")
            report("sample=1 simulated403=true sameItem=true listing=true")
            playAndSeek(koin.get(), card)
        }
    }

    // Change only the detail response. A fresh instance must locate the same item on the real public home page.
    private suspend fun SitePlugin.afterChallenge(url: String, network: HttpClientAdapter): VideoDetail {
        val home = descriptor.baseUrl.trimEnd('/') + "/"
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                check(!request.allowCookies)
                if (request.url == home) return network.execute(request)
                check(request.url == url)
                return SiteHttpResponse(403, url, body = "<title>Checking your browser</title>".encodeToByteArray())
            }
        }
        val fresh = javaClass.getConstructor(HttpClientAdapter::class.java).newInstance(http)
        return requireNotNull(fresh.videoSource).loadVideoDetail(url)
    }

    private suspend fun playAndSeek(session: PlayerSessionController, detail: VideoDetail) = withContext(Dispatchers.Main) {
        val frames = AtomicInteger()
        val output = ImageReader.newInstance(1280, 720, ImageFormat.PRIVATE, 3)
        output.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.use { frames.incrementAndGet() }
        }, Handler(Looper.getMainLooper()))
        try {
            session.setPlaybackHostVisible(true)
            val item = detail.item
            val start = SystemClock.elapsedRealtime()
            session.loadOnline(
                OnlineMediaRequest(
                    item.siteId, item.id, item.url, detail.streams, detail.streams.first().quality,
                    autoPlay = false, streamCacheEnabled = false, seekCacheEnabled = false,
                ),
            )
            val player = requireNotNull(session.currentPlayer())
            player.volume = 0f
            player.setAudioAttributes(player.audioAttributes, false)
            player.setVideoSurface(output.surface)
            player.play()
            player.awaitPlayback { frames.get() > 0 && videoSize.width > 0 && videoSize.height > 0 }
            val first = player.currentPosition
            val size = player.videoSize
            report("firstFrameMs=${SystemClock.elapsedRealtime() - start} video=${size.width}x${size.height}")
            player.awaitPlayback { currentPosition >= first + 3_000 && frames.get() >= 10 }
            val target = player.duration / 2
            check(player.isCurrentMediaItemSeekable && target > player.currentPosition + 1_000)
            val before = frames.get()
            report("playedMs=${player.currentPosition - first} frames=$before durationMs=${player.duration} seekMs=$target")
            player.seekTo(target)
            player.awaitPlayback { currentPosition in target..target + 2_000 && frames.get() > before }
            val resumed = player.currentPosition
            player.awaitPlayback { currentPosition >= resumed + 3_000 && frames.get() >= before + 10 }
            report("resumedAtMs=$resumed endMs=${player.currentPosition} newFrames=${frames.get() - before}")
        } finally {
            output.setOnImageAvailableListener(null, null)
            session.currentPlayer()?.clearVideoSurface()
            session.release()
            output.close()
        }
    }

    private suspend fun ExoPlayer.awaitPlayback(checkpoint: ExoPlayer.() -> Boolean) {
        withTimeout(45_000) {
            while (!isPlaying || !checkpoint()) {
                playerError?.let { error("player=${it.errorCodeName}") }
                delay(100)
            }
        }
    }

    private fun report(metrics: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("ravenPlayback", metrics) })
    }
}
