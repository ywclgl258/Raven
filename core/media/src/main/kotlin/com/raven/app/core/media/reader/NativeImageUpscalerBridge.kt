package com.raven.app.core.media.reader

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.Keep
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ImageUpscaleMode

@Keep
object NativeImageUpscalerBridge : ImageUpscaler {
    private const val TAG = "NativeImageUpscaler"
    private const val MAX_SOURCE_PIXELS = 12_000_000

    private val libraryLoaded: Boolean = try {
        System.loadLibrary("raven_upscaler")
        true
    } catch (error: UnsatisfiedLinkError) {
        RavenLog.w(TAG, "libraven_upscaler unavailable, falling back to original bitmap", error)
        false
    }

    @JvmStatic
    private external fun upscaleArgbNative(
        srcPixels: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
        passes: Int,
    ): IntArray

    override fun upscale(source: Bitmap, mode: ImageUpscaleMode, maxOutputPixels: Long): Bitmap {
        if (!mode.isEnabled || !libraryLoaded || source.isRecycled) return source
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 0 || srcH <= 0 || srcW.toLong() * srcH.toLong() > MAX_SOURCE_PIXELS) return source
        val (dstW, dstH) = computeUpscaleTargetSize(srcW, srcH, mode.factor, maxOutputPixels)
        if (dstW <= srcW && dstH <= srcH) return source

        var softwareCopy: Bitmap? = null
        val readable = if (isHardwareBitmap(source) || source.config != Bitmap.Config.ARGB_8888) {
            source.copy(Bitmap.Config.ARGB_8888, false)?.also { softwareCopy = it } ?: return source
        } else {
            source
        }

        return try {
            val srcPixels = IntArray(srcW * srcH)
            readable.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)
            val passes = when (mode) {
                ImageUpscaleMode.X2 -> 1
                ImageUpscaleMode.X4 -> 2
                ImageUpscaleMode.X8 -> 3
                ImageUpscaleMode.OFF -> 0
            }
            val dstPixels = upscaleArgbNative(srcPixels, srcW, srcH, dstW, dstH, passes)
            if (dstPixels.size != dstW * dstH) return source
            Bitmap.createBitmap(dstPixels, dstW, dstH, Bitmap.Config.ARGB_8888)
        } catch (error: Throwable) {
            RavenLog.w(TAG, "Native upscale failed, returning original bitmap", error)
            source
        } finally {
            softwareCopy?.recycle()
        }
    }

    private fun isHardwareBitmap(bitmap: Bitmap): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
}
