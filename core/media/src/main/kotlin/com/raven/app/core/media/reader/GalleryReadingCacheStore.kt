package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Reading-cache accounting and eviction (LRU by modified time) shared with the gallery page
 * repository. Extracted so cache math can be tested without a repository instance.
 */
internal class GalleryReadingCacheStore(
    private val baseDir: File,
    private val legacyBaseDir: File?,
    private val siteDir: (SiteId) -> File,
    private val keepForever: (String) -> Boolean = { false },
) {
    private val trimLock = Any()
    private val trackedBytes = AtomicLong(UNTRACKED_BYTES)
    private val lastTrimAtMs = AtomicLong(0L)
    private val writesSinceTrim = AtomicInteger(0)

    fun stats(siteId: SiteId): Pair<Int, Long> {
        val files = imagesIn(siteDir(siteId))
        val uniquePages = files.distinctBy { it.nameWithoutExtension }.size
        return uniquePages to files.sumOf(File::length)
    }

    private fun roots(): List<File> = listOfNotNull(baseDir, legacyBaseDir).distinctBy { it.canonicalPath }

    fun totalBytes(): Long = roots().sumOf { root ->
        root.walkTopDown()
            .onEnter { it == root || StorageRootManager.directChild(checkNotNull(it.parentFile), it) }
            .filter { it.isFile && StorageRootManager.directChild(checkNotNull(it.parentFile), it) }
            .sumOf(File::length)
    }

    fun clearSite(siteId: SiteId) {
        synchronized(trimLock) {
            siteDir(siteId).listFiles().orEmpty()
                .filter { it.isFile }
                .forEach { file -> check(file.delete() || !file.exists()) { "部分图页缓存无法删除，请重试" } }
            trackedBytes.set(UNTRACKED_BYTES)
        }
    }

    fun clearAll() {
        synchronized(trimLock) {
            for (root in roots()) {
                for (file in root.walkBottomUp().onEnter {
                    it == root || StorageRootManager.directChild(checkNotNull(it.parentFile), it)
                }) {
                    if (file != root) check(file.delete() || !file.exists()) { "部分图页缓存无法删除，请重试" }
                }
            }
            trackedBytes.set(UNTRACKED_BYTES)
            writesSinceTrim.set(0)
        }
    }

    fun clearBefore(siteId: SiteId, cutoffMs: Long, entries: (File) -> Sequence<File>) {
        if (keepForever(siteId.value)) return
        synchronized(trimLock) {
            for (root in roots()) {
                val dir = File(root, siteId.value)
                if (!dir.isDirectory || !StorageRootManager.directChild(root, dir)) continue
                for (file in entries(dir)) {
                    if (file.lastModified() in 1 until cutoffMs) {
                        check(file.delete() || !file.exists()) { "部分图页缓存无法删除，请重试" }
                    }
                }
            }
            trackedBytes.set(UNTRACKED_BYTES)
        }
    }

    private fun imagesIn(dir: File): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && (it.extension == "image" || it.extension == "strips") }

    /**
     * Tracks a newly written reading-cache page without rescanning the full directory on every write.
     * Falls back to a full [trim] only when untracked, over budget, or past the throttle interval.
     */
    fun onPageStored(
        siteId: SiteId,
        deltaBytes: Long,
        nowMs: Long = System.currentTimeMillis(),
        maxBytes: Long = GalleryPageRepository.READING_CACHE_MAX_BYTES,
    ) {
        if (keepForever(siteId.value)) return
        val safeDelta = deltaBytes.coerceAtLeast(0L)
        val updated = trackedBytes.updateAndGet { current ->
            if (current >= 0L) current + safeDelta else UNTRACKED_BYTES
        }
        val writes = writesSinceTrim.incrementAndGet()
        if (!needsTrim(updated, writes, nowMs, maxBytes)) return
        synchronized(trimLock) {
            if (!needsTrim(trackedBytes.get(), writesSinceTrim.get(), nowMs, maxBytes)) return
            trimLocked(nowMs, maxBytes)
        }
    }

    internal fun trackedBytesOrNull(): Long? = trackedBytes.get().takeIf { it >= 0L }

    private fun needsTrim(bytes: Long, writes: Int, nowMs: Long, maxBytes: Long): Boolean =
        bytes < 0L ||
            bytes > maxBytes ||
            writes >= TRIM_WRITE_INTERVAL ||
            nowMs - lastTrimAtMs.get() >= TRIM_INTERVAL_MS

    fun trim(nowMs: Long = System.currentTimeMillis(), maxBytes: Long = GalleryPageRepository.READING_CACHE_MAX_BYTES) {
        synchronized(trimLock) {
            trimLocked(nowMs, maxBytes)
        }
    }

    private fun trimLocked(nowMs: Long, maxBytes: Long) {
        val siteDirs = baseDir.listFiles().orEmpty().filter { it.isDirectory }
        val orphanCutoff = nowMs - ORPHAN_PART_AGE_MS
        for (dir in siteDirs) {
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(".part") && it.lastModified() in 1 until orphanCutoff }
                .forEach { deleteCacheEntry(it) }
        }
        // Sites that keep pages forever sit outside the shared budget, so their size never
        // pushes another site's reading cache out.
        val files = siteDirs
            .filterNot { keepForever(it.name) }
            .flatMap(::imagesIn)
            .sortedBy { it.lastModified() }
        var total = files.sumOf(File::length)
        for (file in files) {
            if (total <= maxBytes) break
            val len = file.length()
            if (deleteCacheEntry(file)) {
                total -= len
                file.parentFile?.let { parent -> deleteCacheEntry(File(parent, "${file.nameWithoutExtension}.page.json")) }
            }
        }
        trackedBytes.set(total)
        lastTrimAtMs.set(nowMs)
        writesSinceTrim.set(0)
    }

    private fun deleteCacheEntry(file: File): Boolean {
        val deleted = file.delete()
        if (!deleted && file.exists()) RavenLog.w("GalleryReadingCacheStore", "Unable to evict gallery reading cache entry")
        return deleted
    }

    private companion object {
        const val UNTRACKED_BYTES: Long = -1L
        const val TRIM_WRITE_INTERVAL: Int = 64
        const val TRIM_INTERVAL_MS: Long = 60_000L
        const val ORPHAN_PART_AGE_MS: Long = 60L * 60L * 1_000L
    }
}
