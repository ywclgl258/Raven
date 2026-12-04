package com.raven.app.feature.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ReaderScrubPreview(val pageNumber: Int, val bitmap: Bitmap?)

/** Uses the latest scrub target for the cache lookup and throttled single-page fetch. */
internal class ReaderScrubPreviewController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val pageLoader: ReaderPageLoader,
    private val supportsOriginalImages: Boolean,
    private val state: () -> ReaderUiState,
    private val thumbnailSizePx: Int = 240,
) {
    private val _preview = MutableStateFlow<ReaderScrubPreview?>(null)
    val preview: StateFlow<ReaderScrubPreview?> = _preview.asStateFlow()

    private var loadJob: Job? = null
    private val thumbnailLoad = Mutex()

    private data class ThumbnailKey(val mediaId: String, val page: Int, val preferOriginal: Boolean)

    private val thumbnails = object : LinkedHashMap<ThumbnailKey, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThumbnailKey, Bitmap>?): Boolean =
            size > 12
    }

    /** Shows the preview for [pageNumber]; safe to call on every slider movement. */
    fun previewPage(pageNumber: Int) {
        val snapshot = state()
        val detail = snapshot.detail ?: return
        val activeChapter = snapshot.appendedChapters.firstOrNull { it.mediaId == snapshot.displayMediaId }
        val activeDetail = activeChapter?.detail ?: detail
        val sourceRoot = activeChapter?.sourceRoot ?: snapshot.sourceRoot
        val preferOriginal = supportsOriginalImages && snapshot.preferences.preferOriginalImages
        val key = ThumbnailKey(snapshot.displayMediaId, pageNumber, preferOriginal)
        val buffer = activeChapter?.bufferState ?: snapshot.bufferState
        val cached = buffer.pages[pageNumber]?.bitmap ?: thumbnails[key]
        loadJob?.cancel()
        _preview.value = ReaderScrubPreview(pageNumber, cached)
        if (cached != null) return

        loadJob = scope.launch(dispatchers.main) {
            val fromDisk = loadThumbnailOrNull {
                pageLoader.loadCachedThumbnailBitmap(
                    detail = activeDetail,
                    pageIndex = pageNumber,
                    targetSizePx = thumbnailSizePx,
                    preferOriginal = preferOriginal,
                    offlineOnly = snapshot.offlineOnly,
                    sourceRoot = sourceRoot,
                )
            }
            ensureActive()
            val thumbnail = fromDisk ?: if (!snapshot.offlineOnly) {
                delay(SCRUB_PREVIEW_THROTTLE_MS)
                loadThumbnailOrNull {
                    pageLoader.loadThumbnailBitmap(
                        detail = activeDetail,
                        pageIndex = pageNumber,
                        targetSizePx = thumbnailSizePx,
                        preferOriginal = preferOriginal,
                        offlineOnly = false,
                        sourceRoot = sourceRoot,
                    )
                }
            } else {
                null
            }
            ensureActive()
            if (thumbnail != null) {
                thumbnails[key] = thumbnail
                _preview.value = ReaderScrubPreview(pageNumber, thumbnail)
            }
        }
    }

    private suspend fun loadThumbnailOrNull(load: suspend () -> Bitmap?): Bitmap? = try {
        thumbnailLoad.withLock { withContext(dispatchers.io) { load() } }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Clears the capsule and cancels any pending disk decode. */
    fun end() {
        loadJob?.cancel()
        loadJob = null
        _preview.value = null
    }

    /** Releases every retained thumbnail; safe from `onCleared`. */
    fun cancel() {
        end()
        thumbnails.clear()
    }

    companion object {
        const val SCRUB_PREVIEW_THROTTLE_MS: Long = 180L
    }
}

/**
 * Frosted glass capsule floating above the reader scrubber: live page number, percentage and a
 * downsampled thumbnail when one is already cached (skeleton placeholder otherwise).
 */
@Composable
internal fun ReaderScrubPreviewCard(
    preview: ReaderScrubPreview?,
    displayPage: Int,
    displayPercent: Int,
    totalPages: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val safeCoverMode = LocalSafeCoverMode.current
    val bitmap = preview?.takeIf { it.pageNumber == displayPage }?.bitmap
    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.rimHighlight,
        modifier = modifier.testTag(ReaderTestTags.READER_SCRUBBER_PILL),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 52.dp, height = 68.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface3),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null && !safeCoverMode) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "第 $displayPage 页",
                    style = RavenTabularTextStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
                Text(
                    text = "$displayPercent% · 共 $totalPages 页",
                    style = RavenTabularTextStyle.copy(fontSize = 11.sp),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}
