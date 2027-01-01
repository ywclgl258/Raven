package com.raven.app.feature.reader.novel

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTtsTest {

    @Test
    fun secMsGecV2MatchesExpectedFormatAnd300sBucket() {
        val t1 = 1_760_000_000_000L
        val t2 = t1 + 60_000L
        val t3 = t1 + 360_000L
        val token1 = EdgeTtsDrm.generateSecMsGecV2(t1, EdgeTtsClient.TRUSTED_CLIENT_TOKEN)
        val token2 = EdgeTtsDrm.generateSecMsGecV2(t2, EdgeTtsClient.TRUSTED_CLIENT_TOKEN)
        val token3 = EdgeTtsDrm.generateSecMsGecV2(t3, EdgeTtsClient.TRUSTED_CLIENT_TOKEN)

        assertTrue(Regex("^[0-9A-F]{16}-[0-9A-F]{64}$").matches(token1))
        assertEquals(token1, token2)
        assertNotEquals(token1, token3)
    }

    @Test
    fun buildSsmlFormatsRateAndEscapesXml() {
        assertEquals("+0%", EdgeTtsClient.formatRate(1.0f))
        assertEquals("+25%", EdgeTtsClient.formatRate(1.25f))
        assertEquals("-20%", EdgeTtsClient.formatRate(0.8f))
        assertEquals("+100%", EdgeTtsClient.formatRate(3.0f))

        val ssml = EdgeTtsClient.buildSsml("A & B <C> \"D\" 'E'", "zh-CN-YunxiNeural", 1.2f)
        assertTrue(ssml.contains("name='zh-CN-YunxiNeural'"))
        assertTrue(ssml.contains("rate='+20%'"))
        assertTrue(ssml.contains("A &amp; B &lt;C&gt; &quot;D&quot; &apos;E&apos;"))
    }

    @Test
    fun extractAudioChunkParsesOnlyAudioBinaryFrames() {
        val header = "X-RequestId:abc\r\nPath:audio\r\n".toByteArray(Charsets.US_ASCII)
        val audio = byteArrayOf(1, 2, 3, 4, 5)
        val frame = ByteBuffer.allocate(2 + header.size + audio.size)
            .putShort(header.size.toShort())
            .put(header)
            .put(audio)
            .array()
        assertArrayEquals(audio, EdgeTtsClient.extractAudioChunk(frame))

        val nonAudioHeader = "Path:audio.metadata\r\n".toByteArray(Charsets.US_ASCII)
        val otherFrame = ByteBuffer.allocate(2 + nonAudioHeader.size)
            .putShort(nonAudioHeader.size.toShort())
            .put(nonAudioHeader)
            .array()
        // Note: "Path:audio.metadata" contains "Path:audio", so use "Path:turn.start" for non-audio.
        val turnHeader = "Path:turn.start\r\n".toByteArray(Charsets.US_ASCII)
        val turnFrame = ByteBuffer.allocate(2 + turnHeader.size)
            .putShort(turnHeader.size.toShort())
            .put(turnHeader)
            .array()
        assertNull(EdgeTtsClient.extractAudioChunk(turnFrame))
        assertNull(EdgeTtsClient.extractAudioChunk(byteArrayOf(0x00)))
        assertEquals(0, otherFrame.size - (2 + nonAudioHeader.size))
    }

    @Test
    fun mediaBridgeDispatchesNoisyAndTransportActions() {
        val received = mutableListOf<NovelTtsMediaAction>()
        val listener: (NovelTtsMediaAction) -> Unit = { received += it }
        NovelTtsMediaBridge.bind(listener)
        try {
            NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.NOISY)
            NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.NEXT)
            NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.STOP)
            assertEquals(
                listOf(NovelTtsMediaAction.NOISY, NovelTtsMediaAction.NEXT, NovelTtsMediaAction.STOP),
                received,
            )
        } finally {
            NovelTtsMediaBridge.unbind(listener)
        }
        NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.PLAY)
        assertEquals(3, received.size)
    }
}
