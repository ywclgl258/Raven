package com.raven.app.core.media.storage

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.core.graphics.scale
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File

private const val MAX_THUMB_EDGE_PX = 480

internal fun extractLocalVideoThumbnail(video: File, target: File): Boolean {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(video.absolutePath)
        val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return false
        var thumbnail = frame
        try {
            thumbnail = scaleThumbnail(frame)
            return target.outputStream().use { thumbnail.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } finally {
            if (thumbnail !== frame) thumbnail.recycle()
            frame.recycle()
        }
    } finally {
        suspendRunCatching { retriever.release() }
            .onFailure { RavenLog.w("LocalVideoThumbnail", "Unable to release local video thumbnail decoder", it) }
    }
}

private fun scaleThumbnail(source: Bitmap): Bitmap {
    val longEdge = maxOf(source.width, source.height)
    if (longEdge <= MAX_THUMB_EDGE_PX) return source
    val width = (source.width * MAX_THUMB_EDGE_PX.toLong() / longEdge).toInt().coerceAtLeast(1)
    val height = (source.height * MAX_THUMB_EDGE_PX.toLong() / longEdge).toInt().coerceAtLeast(1)
    return source.scale(width, height, filter = true)
}
