package com.raven.app.core.media.reader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.annotation.Keep
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ImageUpscaleMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One cancellable Vulkan job at a time. Failure leaves the decoded preview usable. */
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

    private val aiGate = Mutex()

    @Keep
    private class Task(private val job: Job) {
        fun isCancelled(): Boolean = !job.isActive
    }

    suspend fun upscale(source: Bitmap, mode: ImageUpscaleMode, maxOutputPixels: Long): Bitmap? {
        if (!mode.isEnabled || source.isRecycled) return null
        val ready = modelManager.readyModel(mode.factor) ?: return null
        val size = quickSrInputSize(source.width, source.height, mode.factor, maxOutputPixels) ?: return null
        if (!isReady()) return null
        return aiGate.withLock {
            val context = currentCoroutineContext()
            context.ensureActive()
            val result = upscaleLocked(source, ready, size, Task(context.job))
            context.ensureActive()
            result
        }
    }

    private fun upscaleLocked(
        source: Bitmap,
        ready: DownloadedUpscaleModel,
        size: Pair<Int, Int>,
        task: Task,
    ): Bitmap? {
        val model = ready.entry
        var softwareCopy: Bitmap? = null
        var scaledCopy: Bitmap? = null
        try {
            val readable = if (isHardwareBitmap(source) || source.config != Bitmap.Config.ARGB_8888) {
                source.copy(Bitmap.Config.ARGB_8888, false)?.also { softwareCopy = it } ?: return null
            } else {
                source
            }
            val (workW, workH) = size
            val work = if (workW != readable.width || workH != readable.height) {
                readable.scale(workW, workH, filter = true).also { scaledCopy = it }
            } else {
                readable
            }
            val dstW = workW * model.scale
            val dstH = workH * model.scale
            val started = SystemClock.elapsedRealtime()
            val previousPriority = Process.getThreadPriority(Process.myTid())
            val destination = createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            val success = try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                upscaleBitmapNative(work, destination, ready.paramPath, ready.binPath, model.scale, task)
            } finally {
                Process.setThreadPriority(previousPriority)
            }
            if (!success) {
                if (!task.isCancelled()) RavenLog.w(TAG, "Inference failed for ${model.id}")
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            RavenLog.w(TAG, "QuickSRNet unavailable, keeping preview", error)
            return null
        } finally {
            scaledCopy?.recycle()
            softwareCopy?.recycle()
        }
    }

    private fun loadLibraries(): Boolean = try {
        loadNcnnEngine()
        System.loadLibrary("raven_sr")
        adapterCount = gpuCount()
        true
    } catch (error: UnsatisfiedLinkError) {
        RavenLog.w(TAG, "AI upscaler native libraries unavailable", error)
        false
    }

    /** Prefers the downloaded engine; falls back to a bundled copy on development builds. */
    @SuppressLint("UnsafeDynamicallyLoadedCode") // verifiedPathForLoad() validates digest inside app-private storage.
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
        scale: Int,
        task: Task,
    ): Boolean

    private companion object {
        const val TAG = "NcnnUpscaler"
        const val ADAPTERS_UNRESOLVED: Int = -1
        const val LOAD_RETRY_COOLDOWN_MS: Long = 10_000L
    }
}
