package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class ReaderThumbnails(
    private val session: ReaderSession,
    private val pageLoader: ReaderPageLoader,
) {
    // Even downloaded thumbnails may hold the entire encoded page until sampling finishes.
    private val thumbnailPermits = Semaphore(2)

    suspend fun loadThumbnailBitmap(pageNumber: Int, targetSizePx: Int): Bitmap? {
        val state = session.state
        val detail = state.detail ?: return null
        val ctx = resolveActivePageContext(state, detail, session.mediaId)
        return try {
            thumbnailPermits.withPermit {
                pageLoader.loadThumbnailBitmap(
                    detail = ctx.detail,
                    pageIndex = pageNumber,
                    targetSizePx = targetSizePx,
                    preferOriginal = false,
                    offlineOnly = session.offlineOnly,
                    sourceRoot = ctx.sourceRoot,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            RavenLog.d("ReaderThumbnails", "thumbnail unavailable (${error.javaClass.simpleName})")
            null
        }
    }
}
