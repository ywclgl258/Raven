package com.raven.app.sites.comic

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EhArchiveDownloadTest {
    private val gallery = "https://exhentai.org/g/100/abc123/"
    private val archive = "https://exhentai.org/archiver.php?gid=100&token=abc123"

    @Test
    fun `direct and popup archive links open the same gallery confirmation without action parameters`() {
        val advertised = archive.replace("&", "&amp;") + "&amp;dl=1"
        assertEquals(archive, parse("""<a href="$advertised">Archive Download</a>"""))
        assertEquals(archive, parse("""<a href="#" onclick="return popUp('$archive', 480, 320)">Archive Download</a>"""))
    }

    @Test
    fun `an absent link or one pointing to another origin or gallery does not show as a download`() {
        assertNull(parse("<p>Gallery</p>"))
        for (href in listOf(
            "https://e-hentai.org/archiver.php?gid=100&token=abc123",
            "https://exhentai.org:444/archiver.php?gid=100&token=abc123",
            "/archiver.php?gid=200&token=abc123",
            "/archiver.php?gid=100&token=bad123",
            "/archiver.php?gid=100&gid=200&token=abc123",
        )) {
            assertNull(href, parse("""<a href="$href">Archive Download</a>"""))
        }
    }

    private fun parse(body: String): String? = parseEhArchiveDownloadUrl(Jsoup.parse(body, gallery), gallery)
}
