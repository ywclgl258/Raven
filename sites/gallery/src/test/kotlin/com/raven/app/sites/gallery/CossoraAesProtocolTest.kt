package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CossoraAesProtocolTest {
    @Test
    fun `cossora aes protocol decrypts embed html and enforces trusted host`() {
        val key = "0123456789abcdef0123456789abcdef" // 32 ASCII chars -> 32-byte AES-256 key
        val iv = ByteArray(16) { (it + 1).toByte() }
        val hlsUrl = "https://cdn1.cossora.stream/hls/demo/index.m3u8"
        val posterUrl = "https://cdn1.cossora.stream/img/poster.jpg"

        val encVideo = CossoraAesProtocol.encrypt(hlsUrl, key, iv)
        val encPoster = CossoraAesProtocol.encrypt(posterUrl, key, iv)

        val articleHtml = """
            <iframe src="https://cossora.stream/embed/11111111-2222-3333-4444-555555555555"></iframe>
            <iframe src="https://evil.example/embed/11111111-2222-3333-4444-555555555555"></iframe>
        """.trimIndent()
        val embeds = CossoraAesProtocol.extractEmbeds(articleHtml)
        assertEquals(1, embeds.size)
        assertEquals("video-11111111-2222-3333-4444-555555555555", embeds.first().id)

        val embedHtml = """
            <script>
                const videoURL = '$encVideo';
                const portadaURL = '$encPoster';
                const url = decryptLink(videoURL, '$key');
                const opts = { defaultQuality: '1080p' };
            </script>
        """.trimIndent()
        val media = CossoraAesProtocol.parseEmbedHtml(embedHtml)
        assertEquals(hlsUrl, media.streamUrl)
        assertEquals(posterUrl, media.posterUrl)
        assertEquals("1080p", media.qualityLabel)
    }

    @Test(expected = SiteException.ParseError::class)
    fun `cossora aes protocol rejects decrypted url from untrusted domain`() {
        val key = "0123456789abcdef0123456789abcdef"
        val iv = ByteArray(16) { 0x2A }
        val badUrl = CossoraAesProtocol.encrypt("https://evil.example/video.m3u8", key, iv)
        val embedHtml = """
            const videoURL = '$badUrl';
            decryptLink(videoURL, '$key');
        """.trimIndent()
        CossoraAesProtocol.parseEmbedHtml(embedHtml)
    }

    @Test
    fun `cossora aes protocol attributes errors to caller-supplied siteId rather than hardcoding`() {
        val customSiteId = com.raven.app.core.model.SiteId("custom-gallery")
        val err = runCatching {
            CossoraAesProtocol.parseEmbedHtml("<html>no payload</html>", siteId = customSiteId)
        }.exceptionOrNull()
        assertTrue(err is SiteException.ParseError)
        assertEquals(customSiteId, (err as SiteException.ParseError).siteId)
    }
}
