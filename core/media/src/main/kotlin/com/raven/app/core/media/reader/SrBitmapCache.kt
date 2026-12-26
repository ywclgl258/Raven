package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Memory + WebP disk cache for AI-enhanced page bitmaps. Cache keys include the page identity,
 * model and scale so switching models never serves a stale result.
 */
class SrBitmapCache(
    context: Context,
    memoryBudgetBytes: Int = defaultMemoryBudgetBytes(context),
) {
    private val appContext = context.applicationContext
    private val diskDir = File(appContext.filesDir, "raven_sr/enhanced")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val extension = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "webp" else "jpg"
    private val writeGenerations = mutableMapOf<String, WriteGenerationEntry>()
    private val memoryLock = Any()
    private val trackedDiskBytes = AtomicLong(UNTRACKED_DISK_BYTES)

    private val memory = object : LruCache<String, Bitmap>(memoryBudgetBytes.coerceAtLeast(1)) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    private class WriteGenerationEntry(var activeCount: Int = 0)

    init {
        activeInstance.set(WeakReference(this))
    }

    fun key(
        siteId: String,
        mediaId: String,
        pageIndex: Int,
        preferOriginal: Boolean,
        modelId: String,
        scale: Int,
    ): String {
        val raw = "$CACHE_VERSION|$siteId|$mediaId|$pageIndex|$preferOriginal|$modelId|$scale"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun get(
        key: String,
        memoryOnly: Boolean = false,
        maxPixels: Long = Long.MAX_VALUE,
    ): Bitmap? {
        // LruCache is not thread-safe; every accessor is synchronized on [memoryLock].
        val cached = synchronized(memoryLock) { memory.get(key) }
        if (cached != null && !cached.isRecycled && maxPixels.allows(cached.pixelCount())) return cached
        if (memoryOnly) return null
        val file = fileFor(key)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(file.absolutePath, bounds)
        } catch (error: OutOfMemoryError) {
            RavenLog.w("SrBitmapCache", "Unable to inspect enhanced page bounds", error)
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampleSize = if (maxPixels > 0L) {
            ImageStructureValidator.computeInSampleSize(bounds.outWidth, bounds.outHeight, maxPixels)
        } else {
            1
        }
        val bitmap = try {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return null
        } catch (error: OutOfMemoryError) {
            RavenLog.w("SrBitmapCache", "Unable to decode enhanced page", error)
            return null
        }
        if (!maxPixels.allows(bitmap.pixelCount())) {
            bitmap.recycle()
            return null
        }
        if (sampleSize == 1) {
            synchronized(memoryLock) { putMemoryIfNotSmaller(key, bitmap) }
        }
        return bitmap
    }

    suspend fun remove(key: String) = writeMutex.withLock {
        synchronized(memoryLock) {
            writeGenerations.remove(key)
            memory.remove(key)
        }
        val file = fileFor(key)
        val removedBytes = if (file.isFile) file.length() else 0L
        val deleted = file.delete()
        if (deleted) {
            trackedDiskBytes.updateAndGet { current ->
                if (current >= 0L) (current - removedBytes).coerceAtLeast(0L) else UNTRACKED_DISK_BYTES
            }
        } else if (file.exists()) {
            trackedDiskBytes.set(UNTRACKED_DISK_BYTES)
        }
    }

    suspend fun put(key: String, bitmap: Bitmap, interactive: Boolean) {
        if (bitmap.isRecycled) return
        // Only remove/clear invalidate pending writes. The serialized disk comparison below
        // must still see a larger image when a smaller one arrives before compression starts.
        // Reference-count each generation entry so finished writers clean up map state without
        // invalidating concurrent queued writes for the same key.
        val writeGeneration = synchronized(memoryLock) {
            putMemoryIfNotSmaller(key, bitmap)
            writeGenerations.getOrPut(key) { WriteGenerationEntry() }.also { it.activeCount++ }
        }
        // Never block the reader on WebP encoding. Offline batches wait for the single writer.
        val locked = if (interactive) {
            writeMutex.tryLock()
        } else {
            try {
                writeMutex.lock()
                true
            } catch (error: CancellationException) {
                releaseWriteGeneration(key, writeGeneration)
                throw error
            }
        }
        if (!locked) {
            releaseWriteGeneration(key, writeGeneration)
            return
        }
        scope.launch {
            try {
                if (synchronized(memoryLock) { writeGenerations[key] !== writeGeneration } || bitmap.isRecycled) return@launch
                if (diskPixelCount(fileFor(key)) <= bitmap.pixelCount()) {
                    val deltaBytes = write(key, bitmap)
                    evictDisk(deltaBytes)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                RavenLog.w("SrBitmapCache", "Unable to save enhanced page", error)
            } catch (error: IllegalStateException) {
                RavenLog.w("SrBitmapCache", "Unable to save enhanced page", error)
            } catch (error: OutOfMemoryError) {
                RavenLog.w("SrBitmapCache", "Unable to save enhanced page", error)
            } finally {
                releaseWriteGeneration(key, writeGeneration)
                writeMutex.unlock()
            }
        }
    }

    private fun releaseWriteGeneration(key: String, entry: WriteGenerationEntry) {
        synchronized(memoryLock) {
            if (writeGenerations[key] === entry) {
                entry.activeCount--
                if (entry.activeCount <= 0) {
                    writeGenerations.remove(key)
                }
            }
        }
    }

    internal suspend fun awaitPendingWrites() = writeMutex.withLock {}

    private fun putMemoryIfNotSmaller(key: String, bitmap: Bitmap) {
        val newPixels = bitmap.pixelCount()
        val existing = memory.get(key)
        if (existing == null || existing.isRecycled || newPixels >= existing.pixelCount()) {
            memory.put(key, bitmap)
        }
    }

    private fun diskPixelCount(file: File): Long {
        if (!file.isFile) return 0L
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0L
        return bounds.outWidth.toLong() * bounds.outHeight.toLong()
    }

    private fun Bitmap.pixelCount(): Long = width.toLong() * height.toLong()

    private fun Long.allows(pixels: Long): Boolean = this <= 0L || pixels <= this

    private fun write(key: String, bitmap: Bitmap): Long {
        val target = fileFor(key)
        val previousBytes = if (target.isFile) target.length() else 0L
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else Bitmap.CompressFormat.JPEG
        AtomicFiles.replace(target) { tmp ->
            val saved = tmp.outputStream().use { bitmap.compress(format, 90, it) }
            if (!saved) throw IOException("Unable to encode enhanced page")
        }
        return target.length() - previousBytes
    }

    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            synchronized(memoryLock) { memory.evictAll() }
        }
    }

    fun clear() {
        synchronized(memoryLock) {
            writeGenerations.clear()
            memory.evictAll()
        }
        scope.launch {
            writeMutex.withLock {
                var allDeleted = true
                diskDir.listFiles()?.forEach { file ->
                    if (!file.delete() && file.exists()) allDeleted = false
                }
                trackedDiskBytes.set(if (allDeleted) 0L else UNTRACKED_DISK_BYTES)
            }
        }
    }

    fun diskUsageBytes(): Long = diskDir.listFiles()?.sumOf { it.length() } ?: 0L

    internal fun fileFor(key: String): File = File(diskDir, "$key.$extension")

    private fun evictDisk(deltaBytes: Long) {
        val updated = trackedDiskBytes.updateAndGet { current ->
            if (current >= 0L) (current + deltaBytes).coerceAtLeast(0L) else UNTRACKED_DISK_BYTES
        }
        if (updated in 0L..DISK_BUDGET_BYTES) return
        val files = diskDir.listFiles()?.filter { it.isFile } ?: run {
            trackedDiskBytes.set(0L)
            return
        }
        var total = files.sumOf { it.length() }
        if (total > DISK_BUDGET_BYTES) {
            files.sortedBy { it.lastModified() }.forEach { file ->
                if (total <= DISK_BUDGET_BYTES) return@forEach
                val len = file.length()
                if (file.delete()) total -= len
            }
        }
        trackedDiskBytes.set(total)
    }

    companion object {
        internal const val CACHE_VERSION = "fp32-v1"
        internal const val LOW_RAM_MEMORY_BUDGET_BYTES = 16 * 1024 * 1024
        internal const val DEFAULT_MEMORY_BUDGET_BYTES = 48 * 1024 * 1024
        internal const val DISK_BUDGET_BYTES = 100L * 1024 * 1024
        private const val UNTRACKED_DISK_BYTES = -1L
        private val activeInstance = AtomicReference<WeakReference<SrBitmapCache>?>(null)

        fun trimActiveMemory(level: Int) {
            activeInstance.get()?.get()?.trimMemory(level)
        }

        internal fun defaultMemoryBudgetBytes(isLowRamDevice: Boolean): Int =
            if (isLowRamDevice) LOW_RAM_MEMORY_BUDGET_BYTES else DEFAULT_MEMORY_BUDGET_BYTES

        private fun defaultMemoryBudgetBytes(context: Context): Int {
            val activityManager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            return defaultMemoryBudgetBytes(activityManager?.isLowRamDevice == true)
        }
    }
}
