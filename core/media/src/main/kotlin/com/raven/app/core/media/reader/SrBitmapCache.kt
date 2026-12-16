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

    fun get(key: String, memoryOnly: Boolean = false): Bitmap? {
        memory.get(key)?.let { return it }
        if (memoryOnly) return null
        val file = fileFor(key)
        if (!file.isFile) return null
        val bitmap = try {
            BitmapFactory.decodeFile(file.absolutePath) ?: return null
        } catch (error: OutOfMemoryError) {
            RavenLog.w("SrBitmapCache", "Unable to decode enhanced page", error)
            return null
        }
        memory.put(key, bitmap)
        return bitmap
    }

    suspend fun remove(key: String) = writeMutex.withLock {
        memory.remove(key)
        fileFor(key).delete()
    }

    suspend fun put(key: String, bitmap: Bitmap, interactive: Boolean) {
        memory.put(key, bitmap)
        // Never block the reader on WebP encoding. Offline batches wait for the single writer.
        if (interactive) {
            if (!writeMutex.tryLock()) return
        } else {
            writeMutex.lock()
        }
        scope.launch {
            try {
                write(key, bitmap)
                evictDisk()
            } catch (error: IOException) {
                RavenLog.w("SrBitmapCache", "Unable to save enhanced page", error)
            } finally {
                writeMutex.unlock()
            }
        }
    }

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
        memory.evictAll()
        scope.launch {
            writeMutex.withLock { diskDir.listFiles()?.forEach { it.delete() } }
        }
    }

    fun diskUsageBytes(): Long = diskDir.listFiles()?.sumOf { it.length() } ?: 0L

    private fun fileFor(key: String): File = File(diskDir, "$key.$extension")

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
