package com.raven.app.core.media.reader

import com.raven.app.core.model.SiteId
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A site that keeps read pages forever must survive both reading-cache sweeps. */
class GalleryReadingCacheRetentionTest {

    private val permanent = SiteId("permanent-site")
    private val normal = SiteId("normal-site")
    private val pageBytes = 4096

    private fun writePage(root: File, site: SiteId, key: String, modifiedAtMs: Long): Pair<File, File> {
        val dir = File(root, site.value).apply { mkdirs() }
        val image = File(dir, "$key.image").apply {
            writeBytes(ByteArray(pageBytes))
            setLastModified(modifiedAtMs)
        }
        val meta = File(dir, "$key.page.json").apply {
            writeText("{}")
            setLastModified(modifiedAtMs)
        }
        return image to meta
    }

    private fun store(root: File): GalleryReadingCacheStore = GalleryReadingCacheStore(
        baseDir = root,
        legacyBaseDir = null,
        siteDir = { siteId -> File(root, siteId.value) },
        keepForever = { value -> value == permanent.value },
    )

    @Test
    fun `shared size sweep keeps permanent pages and evicts the rest`() {
        val root = Files.createTempDirectory("raven-retention").toFile()
        try {
            val now = 10_000_000L
            val (permanentImage, permanentMeta) = writePage(root, permanent, "keep", now - 5_000L)
            val (olderNormal, olderMeta) = writePage(root, normal, "older", now - 3_000L)
            val (newerNormal, _) = writePage(root, normal, "newer", now - 1_000L)

            // Room for one page only: the oldest evictable entry goes, never the permanent one.
            store(root).trim(nowMs = now, maxBytes = pageBytes.toLong())

            assertTrue(permanentImage.exists())
            assertTrue(permanentMeta.exists())
            assertFalse(olderNormal.exists())
            assertFalse(olderMeta.exists())
            assertTrue(newerNormal.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `finished reading sweep never deletes permanent pages`() {
        val root = Files.createTempDirectory("raven-retention-age").toFile()
        try {
            val now = 10_000_000L
            val (permanentImage, permanentMeta) = writePage(root, permanent, "keep", now - 9_000L)
            val (normalImage, normalMeta) = writePage(root, normal, "old", now - 9_000L)
            val cache = store(root)
            val cutoff = now - 1_000L

            cache.clearBefore(permanent, cutoff) { dir -> dir.listFiles().orEmpty().asSequence() }
            cache.clearBefore(normal, cutoff) { dir -> dir.listFiles().orEmpty().asSequence() }

            assertTrue(permanentImage.exists())
            assertTrue(permanentMeta.exists())
            assertFalse(normalImage.exists())
            assertFalse(normalMeta.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
