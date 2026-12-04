package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import java.io.File

/**
 * Reading-cache accounting and eviction (LRU by modified time) shared with the gallery page
 * repository. Extracted so cache math can be tested without a repository instance.
 */
internal class GalleryReadingCacheStore(
    private val baseDir: File,
    private val legacyBaseDir: File?,
    private val siteDir: (SiteId) -> File,
) {
    private val trimLock = Any()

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
        }
    }

    fun clearBefore(siteId: SiteId, cutoffMs: Long, entries: (File) -> Sequence<File>) {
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
        }
    }

    private fun imagesIn(dir: File): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && (it.extension == "image" || it.extension == "strips") }

    fun trim(nowMs: Long = System.currentTimeMillis()) {
        synchronized(trimLock) {
            val siteDirs = baseDir.listFiles().orEmpty().filter { it.isDirectory }
            val orphanCutoff = nowMs - ORPHAN_PART_AGE_MS
            for (dir in siteDirs) {
                dir.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".part") && it.lastModified() in 1 until orphanCutoff }
                    .forEach { deleteCacheEntry(it) }
            }
            val files = siteDirs
                .flatMap(::imagesIn)
                .sortedBy { it.lastModified() }
            var total = files.sumOf(File::length)
            for (file in files) {
                if (total <= GalleryPageRepository.READING_CACHE_MAX_BYTES) break
                val len = file.length()
                if (deleteCacheEntry(file)) {
                    total -= len
                    file.parentFile?.let { parent -> deleteCacheEntry(File(parent, "${file.nameWithoutExtension}.page.json")) }
                }
            }
        }
    }

    private fun deleteCacheEntry(file: File): Boolean {
        val deleted = file.delete()
        if (!deleted && file.exists()) RavenLog.w("GalleryReadingCacheStore", "Unable to evict gallery reading cache entry")
        return deleted
    }

    private companion object {
        const val ORPHAN_PART_AGE_MS: Long = 60L * 60L * 1_000L
    }
}
