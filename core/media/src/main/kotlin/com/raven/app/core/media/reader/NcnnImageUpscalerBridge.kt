package com.raven.app.core.media.reader

import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.annotation.Keep
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ImageUpscaleMode
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * AI upscaler backed by ncnn Vulkan and an on-demand downloaded model.
 *
 * Returns null whenever the native library, Vulkan GPU, model, or size budget is
 * unavailable, so callers fall back to the classical Rust upscaler.
 */
@Keep
class NcnnImageUpscalerBridge(
    private val modelManager: UpscaleModelManager,
    private val engineInstaller: UpscaleEngineInstaller? = null,
) {
    @Volatile
    private var adapterCount: Int = ADAPTERS_UNRESOLVED

    @Volatile
    private var lastLoadFailureAt: Long = 0L

    /** Loads the downloaded engine on first use, so installing it later needs no restart. */
    fun isReady(): Boolean = ensureLoaded() && adapterCount > 0

    @Synchronized
    private fun ensureLoaded(): Boolean {
        if (adapterCount > ADAPTERS_UNRESOLVED) return true
        val now = SystemClock.elapsedRealtime()
        if (lastLoadFailureAt != 0L && now - lastLoadFailureAt < LOAD_RETRY_COOLDOWN_MS) return false
        val loaded = loadLibraries()
        if (!loaded) lastLoadFailureAt = now
        return loaded
    }

    private val aiGate = Semaphore(1)
    private val cancelFlag = AtomicBoolean(false)

    fun cancelActive() {
        cancelFlag.set(true)
    }

    fun upscale(source: Bitmap, mode: ImageUpscaleMode, maxOutputPixels: Long): Bitmap? {
        if (!isReady() || !mode.isEnabled || source.isRecycled) return null
        val ready = modelManager.readyModel() ?: return null
        val model = ready.entry
        if (model.scale != mode.factor) return null
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 0 || srcH <= 0) return null
        if (srcW.toLong() * srcH > MAX_SOURCE_PIXELS) return null

        try {
            aiGate.acquire()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }
        try {
            cancelFlag.set(false)
            return upscaleLocked(source, model, ready, maxOutputPixels)
        } finally {
            aiGate.release()
        }
    }

    private fun upscaleLocked(
        source: Bitmap,
        model: UpscaleModelEntry,
        ready: DownloadedUpscaleModel,
        maxOutputPixels: Long,
    ): Bitmap? {
        var softwareCopy: Bitmap? = null
        var scaledCopy: Bitmap? = null
        try {
            val readable = if (isHardwareBitmap(source) || source.config != Bitmap.Config.ARGB_8888) {
                source.copy(Bitmap.Config.ARGB_8888, false)?.also { softwareCopy = it } ?: return null
            } else {
                source
            }
            val srcPixels = readable.width.toLong() * readable.height
            val scaleDown = if (srcPixels > AI_SOURCE_PIXEL_CAP) {
                sqrt(AI_SOURCE_PIXEL_CAP / srcPixels)
            } else {
                1.0
            }
            val work = if (scaleDown < 1.0) {
                val workW = (readable.width * scaleDown).roundToInt().coerceAtLeast(1)
                val workH = (readable.height * scaleDown).roundToInt().coerceAtLeast(1)
                readable.scale(workW, workH, filter = true).also { scaledCopy = it }
            } else {
                readable
            }
            val workW = work.width
            val workH = work.height
            val dstW = workW * model.scale
            val dstH = workH * model.scale
            if (dstW.toLong() * dstH > maxOutputPixels) return null

            val started = SystemClock.elapsedRealtime()
            val previousPriority = Process.getThreadPriority(Process.myTid())
            val destination = try {
                createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            } catch (error: Throwable) {
                RavenLog.w(TAG, "Unable to allocate ${dstW}x$dstH AI bitmap", error)
                return null
            }
            val success = try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                upscaleBitmapNative(
                    work,
                    destination,
                    ready.paramPath,
                    ready.binPath,
                    model.inputName,
                    model.outputName,
                    model.prePad,
                    model.internalCrop,
                    cancelFlag,
                    true,
                )
            } finally {
                Process.setThreadPriority(previousPriority)
            }
            if (!success) {
                destination.recycle()
                return null
            }
            RavenLog.i(
                TAG,
                "${model.id} ${model.scale}x ${readable.width}x${readable.height} -> " +
                    "${workW}x$workH -> ${dstW}x$dstH in " +
                    "${SystemClock.elapsedRealtime() - started}ms (gpu=$adapterCount)",
            )
            return destination
        } catch (error: Throwable) {
            RavenLog.w(TAG, "ncnn upscale failed, falling back to classic", error)
            return null
        } finally {
            scaledCopy?.recycle()
            softwareCopy?.recycle()
        }
    }

    private fun loadLibraries(): Boolean = try {
        loadNcnnEngine()
        System.loadLibrary("raven_sr")
        adapterCount = runCatching { gpuCount() }.getOrDefault(0)
        true
    } catch (error: UnsatisfiedLinkError) {
        RavenLog.w(TAG, "AI upscaler native libraries unavailable", error)
        false
    }

    /** Prefers the downloaded engine; falls back to a bundled copy on development builds. */
    private fun loadNcnnEngine() {
        if (engineInstaller == null) {
            System.loadLibrary("ncnn")
            return
        }
        val path = engineInstaller.verifiedPathForLoad() ?: throw UnsatisfiedLinkError("No verified upscale engine")
        System.load(path)
    }

    private fun isHardwareBitmap(bitmap: Bitmap): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE

    private external fun gpuCount(): Int

    private external fun upscaleBitmapNative(
        srcBitmap: Bitmap,
        dstBitmap: Bitmap,
        paramPath: String,
        binPath: String,
        inputName: String,
        outputName: String,
        prePad: Int,
        internalCrop: Boolean,
        cancelFlag: AtomicBoolean,
        useGpu: Boolean,
    ): Boolean

    private companion object {
        const val TAG = "NcnnUpscaler"
        const val ADAPTERS_UNRESOLVED: Int = -1
        const val LOAD_RETRY_COOLDOWN_MS: Long = 10_000L
        const val MAX_SOURCE_PIXELS: Long = 4_000_000L
        const val AI_SOURCE_PIXEL_CAP: Double = 1_200_000.0
    }
}
