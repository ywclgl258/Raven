package com.raven.app.desktop.player

import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsLibMpvPlayerTest {
    private class RecordingMpvBackend : MpvBackend {
        override val nativeLoaded: Boolean = true
        val options = LinkedHashMap<String, String>()
        val properties = LinkedHashMap<String, String>()
        val commands = mutableListOf<List<String>>()
        var closed: Boolean = false

        override fun setOption(name: String, value: String) {
            options[name] = value
        }

        override fun setProperty(name: String, value: String) {
            properties[name] = value
        }

        override fun getProperty(name: String): String? = properties[name]

        override fun command(vararg args: String) {
            commands += args.toList()
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun configuresD3d11vaAssSrtVolumeBoostAbLoopAndWid() = runTest {
        val backend = RecordingMpvBackend()
        val port = WindowsLibMpvPlayerPort(backend)
        try {
            assertEquals("gpu", backend.options["vo"])
            assertEquals("d3d11va-copy", backend.options["hwdec"])
            assertEquals("yes", backend.options["sub-ass"])
            assertEquals("200", backend.options["volume-max"])

            port.attachWindowHandle(0x1234L)
            assertEquals("4660", backend.properties["wid"])

            port.load(
                VideoMediaRequest(
                    streamUrl = "http://127.0.0.1:45123/stream/ep1?token=secret",
                    title = "Episode 1",
                    headers = mapOf("Referer" to "https://hanime1.me/"),
                    startPositionMs = 5_000L,
                    subtitles = listOf(
                        VideoSubtitleTrack("zh", "中文", "zh", url = "file:///ep1.ass", external = true),
                    ),
                ),
            )
            assertEquals(VideoPlaybackStatus.PLAYING, port.snapshot.value.status)
            assertEquals(
                listOf("loadfile", "http://127.0.0.1:45123/stream/ep1?token=secret", "replace"),
                backend.commands.first(),
            )
            assertEquals(
                listOf("sub-add", "file:///ep1.ass", "auto", "中文", "zh"),
                backend.commands[1],
            )
            assertEquals("Referer: https://hanime1.me/", backend.properties["http-header-fields"])

            port.setSpeed(1.5f)
            assertEquals("1.50", backend.properties["speed"])

            port.setVolume(volumePercent = 80, boostPercent = 150)
            assertEquals("120", backend.properties["volume"])

            port.selectSubtitle("1")
            assertEquals("1", backend.properties["sid"])

            port.setSubtitleStyle(VideoSubtitleStyle(fontScale = 1.25f, offsetMs = -750, bottomMarginPercent = 8, bold = true))
            assertEquals("-0.750", backend.properties["sub-delay"])
            assertEquals("1.25", backend.properties["sub-scale"])
            assertEquals("92", backend.properties["sub-pos"])
            assertEquals("yes", backend.properties["sub-bold"])

            port.setAbLoop(VideoAbLoop(10_000L, 25_000L))
            assertEquals("10.000", backend.properties["ab-loop-a"])
            assertEquals("25.000", backend.properties["ab-loop-b"])
            port.setAbLoop(null)
            assertEquals("no", backend.properties["ab-loop-a"])
            assertEquals("no", backend.properties["ab-loop-b"])
            assertNull(port.snapshot.value.abLoop)

            port.setHardwareDecoding(false)
            assertEquals("no", backend.properties["hwdec"])

            port.setDetachedWindow(true)
            port.setAlwaysOnTop(true)
            assertTrue(port.snapshot.value.detachedWindow)
            assertTrue(port.snapshot.value.alwaysOnTop)

            port.stop()
            assertEquals(VideoPlaybackStatus.IDLE, port.snapshot.value.status)
            assertEquals("stop", backend.commands.last().first())
        } finally {
            port.close()
        }
        assertTrue(backend.closed)
    }

    @Test
    fun fallsBackGracefullyWhenMpvDllIsMissing() {
        val backend = LibMpvLoader.openOrFallback(searchDirs = listOf(File("nonexistent-dir-for-test")))
        backend.use {
            if (!it.nativeLoaded) {
                it.setOption("hwdec", "d3d11va-copy")
                assertEquals("d3d11va-copy", it.getProperty("hwdec"))
                assertFalse(it.nativeLoaded)
            }
        }
    }
}
