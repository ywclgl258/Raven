package com.raven.app.core.media.reader

import com.raven.app.core.model.SiteId
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun `incremental tracking skips redundant trims until budget, count, time, or invalidation`() {
        val root = Files.createTempDirectory("raven-retention-inc").toFile()
        try {
            val cache = store(root)
            val now = 20_000_000L
            val maxBytes = (pageBytes * 2).toLong()

            // Permanent site never initializes or advances tracked bytes.
            writePage(root, permanent, "perm", now - 5_000L)
            cache.onPageStored(permanent, pageBytes.toLong(), nowMs = now, maxBytes = maxBytes)
            assertNull(cache.trackedBytesOrNull())

            // First tracked write calibrates against disk state.
            val (first, _) = writePage(root, normal, "first", now - 4_000L)
            cache.onPageStored(normal, pageBytes.toLong(), nowMs = now, maxBytes = maxBytes)
            assertEquals(pageBytes.toLong(), cache.trackedBytesOrNull())

            // A sneaky out-of-band file beyond budget is not scanned while inside budget/write/time thresholds.
            val (sneaky, _) = writePage(root, normal, "sneaky", now - 3_000L)
            val (extra, _) = writePage(root, normal, "extra", now - 2_000L)
            cache.onPageStored(normal, pageBytes.toLong(), nowMs = now + 1_000L, maxBytes = maxBytes)
            assertTrue(first.exists())
            assertTrue(sneaky.exists())
            assertTrue(extra.exists())
            assertEquals((pageBytes * 2).toLong(), cache.trackedBytesOrNull())

            // Crossing the budget triggers a real trim and recalibrates tracked bytes.
            cache.onPageStored(normal, pageBytes.toLong(), nowMs = now + 2_000L, maxBytes = maxBytes)
            assertFalse(first.exists())
            assertTrue(sneaky.exists())
            assertTrue(extra.exists())
            assertEquals(maxBytes, cache.trackedBytesOrNull())

            // Time-throttle (60s) also triggers a recalibration trim.
            val (later, _) = writePage(root, normal, "later", now + 62_000L)
            cache.onPageStored(normal, 0L, nowMs = now + 65_000L, maxBytes = maxBytes)
            assertFalse(sneaky.exists())
            assertTrue(extra.exists())
            assertTrue(later.exists())
            assertEquals(maxBytes, cache.trackedBytesOrNull())

            // Deletions invalidate trackedBytes back to untracked.
            cache.clearSite(normal)
            assertNull(cache.trackedBytesOrNull())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `write count throttle triggers trim after 64 writes`() {
        val root = Files.createTempDirectory("raven-retention-writes").toFile()
        try {
            val cache = store(root)
            val now = 30_000_000L
            val maxBytes = 1024L * 1024L
            val (initial, _) = writePage(root, normal, "seed", now - 5_000L)
            cache.onPageStored(normal, pageBytes.toLong(), nowMs = now, maxBytes = maxBytes)
            assertEquals(pageBytes.toLong(), cache.trackedBytesOrNull())

            // Place an orphan .part file; 63 small writes must not trigger a scan yet.
            val orphanPart = File(File(root, normal.value), "stale.part").apply {
                writeBytes(ByteArray(32))
                setLastModified(now - 7_200_000L)
            }
            repeat(63) {
                cache.onPageStored(normal, 0L, nowMs = now + 100L, maxBytes = maxBytes)
            }
            assertTrue(initial.exists())
            assertTrue(orphanPart.exists())

            // 64th write hits TRIM_WRITE_INTERVAL and sweeps orphan .part files.
            cache.onPageStored(normal, 0L, nowMs = now + 200L, maxBytes = maxBytes)
            assertFalse(orphanPart.exists())
            assertEquals(pageBytes.toLong(), cache.trackedBytesOrNull())
        } finally {
            root.deleteRecursively()
        }
    }
}
