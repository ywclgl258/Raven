package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import com.raven.app.core.designsystem.theme.estimateFrameLuminance

/**
 * Samples the live [TextureView] into a tiny bitmap and estimates its average luminance so the
 * Clear-glass overlays can activate the 35% dimming layer over bright video frames.
 */
internal class PlayerFrameBrightnessSampler(
    private val sampleWidth: Int = SAMPLE_WIDTH,
    private val sampleHeight: Int = SAMPLE_HEIGHT,
) {
    private var textureView: TextureView? = null
    private var bitmap: Bitmap? = null
    private var pixels: IntArray = IntArray(0)

    fun attach(root: View?) {
        textureView = findTextureView(root)
    }

    fun sample(): Float? {
        val view = textureView ?: return null
        if (!view.isAvailable) return null
        val target = bitmap ?: runCatching {
            createBitmap(sampleWidth, sampleHeight)
        }.getOrNull()?.also { bitmap = it } ?: return null
        val copied = runCatching { view.getBitmap(target) }.getOrNull() ?: return null
        val count = sampleWidth * sampleHeight
        if (pixels.size != count) pixels = IntArray(count)
        copied.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight)
        return estimateFrameLuminance(pixels)
    }

    fun release() {
        textureView = null
        bitmap?.recycle()
        bitmap = null
        pixels = IntArray(0)
    }

    companion object {
        const val SAMPLE_WIDTH = 32
        const val SAMPLE_HEIGHT = 18
    }
}

internal fun findTextureView(view: View?): TextureView? = when (view) {
    null -> null
    is TextureView -> view
    is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findTextureView(view.getChildAt(it)) }
    else -> null
}