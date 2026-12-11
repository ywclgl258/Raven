package com.raven.app.feature.reader

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.raven.app.core.common.log.RavenLog
internal class ReaderThumbnails(
    private val session: ReaderSession,
    private val pageLoader: ReaderPageLoader,
) {
    private val onlineThumbnailSemaphore = Semaphore(2)

    suspend fun loadThumbnailBitmap(pageNumber: Int, targetSizePx: Int): Bitmap? {
        val state = session.state
        val detail = state.detail ?: return null
        val ctx = resolveActivePageContext(state, detail, session.mediaId)
        val loaderCall: suspend () -> Bitmap? = {
            pageLoader.loadThumbnailBitmap(
                detail = ctx.detail,
                pageIndex = pageNumber,
                targetSizePx = targetSizePx,
                preferOriginal = false,
                offlineOnly = session.offlineOnly,
                sourceRoot = ctx.sourceRoot,
            )
        }
        return try {
            if (session.offlineOnly || session.siteId.isLocal) {
                loaderCall()
            } else {
                onlineThumbnailSemaphore.withPermit { loaderCall() }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            RavenLog.d("ReaderThumbnails", "thumbnail unavailable (${error.javaClass.simpleName})")
            null
        }
    }
}
