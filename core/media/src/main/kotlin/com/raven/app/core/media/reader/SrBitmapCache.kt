package com.raven.app.core.media.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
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
class SrBitmapCache(context: Context) {
    private val appContext = context.applicationContext
    private val diskDir = File(appContext.filesDir, "raven_sr/enhanced")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val extension = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "webp" else "jpg"
    private val generation = AtomicLong(0L)
    private val writeGenerations = ConcurrentHashMap<String, Long>()
    private val memoryLock = Any()

    private val memory = object : LruCache<String, Bitmap>(MEMORY_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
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
            putMemoryIfNotSmaller(key, bitmap)
        }
        return bitmap
    }

    suspend fun remove(key: String) = writeMutex.withLock {
        nextGeneration(key)
        synchronized(memoryLock) { memory.remove(key) }
        fileFor(key).delete()
    }

    suspend fun put(key: String, bitmap: Bitmap, interactive: Boolean) {
        if (bitmap.isRecycled) return
        val writeGeneration = nextGeneration(key)
        putMemoryIfNotSmaller(key, bitmap)
        // Never block the reader on WebP encoding. Offline batches wait for the single writer.
        if (interactive) {
            if (!writeMutex.tryLock()) return
        } else {
            writeMutex.lock()
        }
        scope.launch {
            try {
                if (writeGenerations[key] != writeGeneration || bitmap.isRecycled) return@launch
                if (diskPixelCount(fileFor(key)) <= bitmap.pixelCount()) {
                    write(key, bitmap)
                    evictDisk()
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
                writeMutex.unlock()
            }
        }
    }

    internal suspend fun awaitPendingWrites() = writeMutex.withLock {}

    private fun nextGeneration(key: String): Long {
        val next = generation.incrementAndGet()
        writeGenerations[key] = next
        return next
    }

    private fun putMemoryIfNotSmaller(key: String, bitmap: Bitmap) {
        val newPixels = bitmap.pixelCount()
        // Compare and put under one lock so concurrent puts of different sizes stay ordered.
        synchronized(memoryLock) {
            val existing = memory.get(key)
            if (existing == null || existing.isRecycled || newPixels >= existing.pixelCount()) {
                memory.put(key, bitmap)
            }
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

    private fun write(key: String, bitmap: Bitmap) {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else Bitmap.CompressFormat.JPEG
        AtomicFiles.replace(fileFor(key)) { tmp ->
            val saved = tmp.outputStream().use { bitmap.compress(format, 90, it) }
            if (!saved) throw IOException("Unable to encode enhanced page")
        }
    }

    fun clear() {
        generation.incrementAndGet()
        writeGenerations.clear()
        synchronized(memoryLock) { memory.evictAll() }
        scope.launch {
            writeMutex.withLock { diskDir.listFiles()?.forEach { it.delete() } }
        }
    }

    fun diskUsageBytes(): Long = diskDir.listFiles()?.sumOf { it.length() } ?: 0L

    internal fun fileFor(key: String): File = File(diskDir, "$key.$extension")

    private fun evictDisk() {
        val files = diskDir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_BUDGET_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= DISK_BUDGET_BYTES) return@forEach
            total -= file.length()
            file.delete()
        }
    }

    private companion object {
        const val CACHE_VERSION = "fp32-v1"
        const val MEMORY_BUDGET_BYTES = 48 * 1024 * 1024
        const val DISK_BUDGET_BYTES = 100L * 1024 * 1024
    }
}
