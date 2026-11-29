package com.raven.app.core.media.reader

import android.graphics.Bitmap
import android.os.Process
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Android bridge that feeds a decoded page [Bitmap] to the pure-JVM [AutoMarginDetector].
 *
 * Reads only one line at a time into a single reusable `IntArray`, so detection adds no
 * secondary bitmap allocation and never mutates the source bitmap or its disk cache entry.
 */
object AutoMarginBitmapScanner {
    private val dispatcher by lazy {
        Executors.newSingleThreadExecutor { runWorker ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                runWorker.run()
            }, "raven-reader-margins")
        }.asCoroutineDispatcher()
    }

    suspend fun detect(bitmap: Bitmap): NormalizedCropRect = withContext(dispatcher) {
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) {
            return@withContext NormalizedCropRect.NONE
        }
        val scanContext = coroutineContext
        AutoMarginDetector.detect(
            object : PagePixelLineReader {
                override val width: Int = bitmap.width
                override val height: Int = bitmap.height

                override fun readLine(horizontal: Boolean, x: Int, y: Int, count: Int, dest: IntArray) {
                    scanContext.ensureActive()
                    if (horizontal) {
                        bitmap.getPixels(dest, 0, count, x, y, count, 1)
                    } else {
                        bitmap.getPixels(dest, 0, 1, x, y, 1, count)
                    }
                }
            },
        )
    }
}
