package com.raven.app.feature.reader

import com.raven.app.core.media.download.ActiveReaderSessions
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal inline fun <T> readerResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}

internal class ReaderSession(
    route: RavenRoute.Reader,
    siteRegistry: SiteRegistry,
    playbackQueueStore: PlaybackQueueStore,
) {
    private val parsedSiteId = runCatching { SiteId.of(route.siteId) }.getOrNull()
    val siteId = parsedSiteId ?: SiteId.GLOBAL
    val isInvalidSiteId = parsedSiteId == null
    val mediaId = route.mediaId
    val offlineOnly = route.offlineOnly || siteId.isLocal
    val plugin = if (isInvalidSiteId) null else siteRegistry.record(siteId)
    private val descriptor = plugin?.descriptor
    val supportsOriginalImages = descriptor?.hasCapability(SiteCapability.ORIGINAL_IMAGES) == true

    // Keep placeholder geometry across reading mode changes, reloads, and configuration changes.
    val sharedAspectRatios: MutableMap<Int, Float> = ConcurrentHashMap()

    /** Pixel budget derived from the reader viewport; 0 until the first layout pass. */
    @Volatile var viewportDecodeBudget: Long = 0L

    private val mutableState = MutableStateFlow(
        ReaderUiState(
            siteId = siteId,
            mediaId = mediaId,
            url = route.url,
            offlineOnly = offlineOnly,
            siteDisplayName = when {
                isInvalidSiteId -> route.siteId
                siteId.isLocal -> "本地导入"
                descriptor != null -> descriptor.displayName
                else -> siteId.value
            },
            supportsOriginalImages = supportsOriginalImages,
            supportsChallengeVerification = descriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true,
            currentPage = route.startPage.coerceAtLeast(1),
            queueSession = if (isInvalidSiteId) null else playbackQueueStore.sessionFor(route.queueToken, siteId, mediaId),
        ),
    )
    val uiState = mutableState.asStateFlow()
    val state get() = mutableState.value

    private val mutableEvents = MutableSharedFlow<ReaderEvent>(extraBufferCapacity = 8)
    val events = mutableEvents.asSharedFlow()
    private val mutableStripScrollRequests = MutableStateFlow<StripScrollRequest?>(null)
    val stripScrollRequests = mutableStripScrollRequests.asStateFlow()

    val commands = ReaderPendingCommands<ReaderEvent>()

    fun update(transform: (ReaderUiState) -> ReaderUiState) = mutableState.update(transform)
    suspend fun emitEvent(event: ReaderEvent) {
        if (event is ReaderEvent.ScrollToPage) {
            rememberStripScrollRequest(event)
            mutableEvents.emit(event)
        } else {
            commands.publish(event)
        }
    }
    fun tryEmitEvent(event: ReaderEvent): Boolean {
        if (event !is ReaderEvent.ScrollToPage) return commands.publish(event)
        rememberStripScrollRequest(event)
        return mutableEvents.tryEmit(event)
    }

    private fun rememberStripScrollRequest(target: ReaderEvent.ScrollToPage) {
        mutableStripScrollRequests.value = target.takeIf { state.preferences.mode == ReaderMode.STRIP }
            ?.let(::StripScrollRequest)
    }

    fun acceptStripProgress(request: StripScrollRequest?): Boolean {
        if (state.preferences.mode != ReaderMode.STRIP || stripScrollRequests.value !== request) return false
        request?.applied = true
        if (state.pendingStripRestoreOffsetPx != null) update { it.copy(pendingStripRestoreOffsetPx = null) }
        return true
    }

    fun notice(message: String) = update {
        it.copy(
            snackbarMessage = message,
            snackbarEventId = it.snackbarEventId + 1L,
        )
    }

    fun protectOpenDownloads(activeReaderSessions: ActiveReaderSessions?): () -> Unit = activeReaderSessions?.register {
        val state = uiState.value
        buildSet {
            add("${state.siteId}:${state.mediaId}")
            state.appendedChapters.forEach { add("${state.siteId}:${it.mediaId}") }
        }
    } ?: {}
}
