@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media

import androidx.annotation.Keep
import androidx.media3.exoplayer.offline.Download
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent.*
import com.raven.app.core.media.download.activeTransfer
import kotlinx.coroutines.CancellationException

// Wire order is part of executeV1. Append only.
internal enum class MediaEvent {
    VIDEO_ATTACH,
    VIDEO_STOP,
    VIDEO_REVOKE,
    VIDEO_DESTROY,
    AUDIO_ATTACH,
    AUDIO_STOP,
    AUDIO_DESTROY,
    GALLERY_CREATE,
    GALLERY_START,
    GALLERY_DRAIN,
    GALLERY_PAUSE,
    GALLERY_TIMEOUT,
    GALLERY_DESTROY,
    DOWNLOAD_CHANGED,
    DOWNLOAD_REMOVED,
    DOWNLOAD_INIT,
    DOWNLOAD_PAUSED,
    DOWNLOAD_REQUIREMENTS,
    VIDEO_TIMEOUT,
    VIDEO_PAUSED,
    HANDOFF,
    RESTORE,
    RELEASE,
    IMPORT_DOWNLOAD,
    RESERVE_DOWNLOAD,
    ACKNOWLEDGE_DOWNLOAD,
    FORGET_DOWNLOAD,
    RECHECK_QUEUE,
    AUTO_REFRESH,
    MANUAL_RETRY,
    PROJECTED,
}

internal enum class MediaEffect {
    CANCEL_SETTINGS,
    CANCEL_PROGRESS,
    CANCEL_CHECKPOINT,
    CLEAR_REVOKE,
    REMOVE_LISTENER,
    CHECKPOINT,
    CLEAR_REQUEST,
    REMOVE_SESSION,
    ADD_SESSION,
    ADD_LISTENER,
    PUBLISH_REQUEST,
    TRACK_PROGRESS,
    OBSERVE_SETTINGS,
    LOST_PREVIOUS,
    LOST_PENDING,
    CANCEL_SCOPE,
    CLEAR_LISTENER,
    STOP_SERVICE,
    CANCEL_OBSERVER,
    START_FOREGROUND,
    START_PROGRESS,
    ACQUIRE_WAKE,
    RELEASE_WAKE,
    START_PUMP,
    CLEAR_PUMP,
    CANCEL_PUMP,
    PAUSE_ALL,
    PAUSE_TIMEOUT,
    STOP_FOREGROUND,
    STOP_LATEST,
    MARK_RUNNING,
    MARK_STOPPING,
    ACK_REQUEST,
    ACK_QUEUE,
    POLL,
    CLEAR_SNAPSHOT,
    ON_FAILED,
    CLEAR_RETRY,
    NOTIFY_COMPLETE,
    PROJECT,
    SIGNAL,
    FORGET,
    ON_REMOVED,
    SCHEDULE,
    ADOPT_WAITING,
    PROJECT_ALL,
    SET_ACTIVITY,
    ENABLE_CONTROLS,
    DISABLE_VIDEO,
    SET_WAKE,
    START_SERVICE,
    RESTORE_CONTROLS,
    CLEAR_METADATA,
    CLEAR_ACTIVITY,
    RESTORE_VIDEO,
    RESTORED,
    CLEAR_WAKE,
    RELEASE_SESSION,
    CLEAR_PLAYER,
    STOP_HANDOFF,
    RESERVE_IMPORT,
    WAIT_FOR_TURN,
    CLEAR_IMPORT,
    RESERVE_SLOT,
    RELEASE_SLOT,
    CLEAR_SLOT,
    ALLOW_DISPATCH,
    REFRESH_STREAM,
    NOTIFY_FAILURE,
    ALLOW_RETRY,
    DISCARD_SPANS,
}

/** One synchronous call on the originating looper. No session, request or JVM handle is stored in Rust. */
@Keep
internal class NativeMediaCommands(private val perform: (MediaEffect) -> Unit) {
    private var failure: Exception? = null
    private external fun executeV1(event: Int, state: Int): Boolean

    private fun applyEffect(id: Int): Boolean {
        return try {
            perform(MediaEffect.entries[id])
            true
        } catch (error: Exception) {
            // Defer rethrow only until Rust has unwound acquired resources.
            // Cancellation takes precedence even if a cleanup step also fails.
            val previous = failure
            if (previous == null || error is CancellationException && previous !is CancellationException) {
                previous?.let(error::addSuppressed)
                failure = error
            } else if (error !== previous) {
                previous.addSuppressed(error)
            }
            false
        }
    }

    fun run(event: MediaEvent, state: Int = 0) {
        if (RustParsers.available) {
            val handled = executeV1(event.ordinal, state)
            failure?.let { throw it }
            check(handled) { "Native media command failed for $event" }
        } else {
            compatible(event, state)
            failure?.let { throw it }
        }
    }

    /** For builds without the optional native library. Never replay a partially applied native operation. */
    private fun compatible(event: MediaEvent, state: Int) {
        fun setup(vararg effects: MediaEffect) = effects.all { applyEffect(it.ordinal) }
        fun cleanup(vararg effects: MediaEffect): Boolean {
            effects.forEach { applyEffect(it.ordinal) }
            return failure == null
        }
        fun detach() = cleanup(CANCEL_SETTINGS, CANCEL_PROGRESS, CANCEL_CHECKPOINT, CLEAR_REVOKE,
            REMOVE_LISTENER, CHECKPOINT, CLEAR_REQUEST, REMOVE_SESSION)
        fun restore() {
            cleanup(RESTORE_CONTROLS, CLEAR_METADATA, CLEAR_ACTIVITY)
            setup(RESTORE_VIDEO, RESTORED)
            cleanup(CLEAR_WAKE)
        }
        when (event) {
            VIDEO_ATTACH -> {
                if (detach()) {
                    if (setup(ADD_SESSION, ADD_LISTENER, PUBLISH_REQUEST, TRACK_PROGRESS, OBSERVE_SETTINGS)) return
                    detach()
                }
                cleanup(LOST_PENDING, STOP_SERVICE)
            }
            VIDEO_STOP -> {
                detach()
                cleanup(LOST_PREVIOUS, LOST_PENDING, STOP_SERVICE)
            }
            VIDEO_REVOKE -> {
                detach()
                cleanup(STOP_SERVICE)
            }
            VIDEO_DESTROY -> {
                detach()
                cleanup(CANCEL_SCOPE, CLEAR_LISTENER, LOST_PREVIOUS)
            }
            AUDIO_ATTACH -> if (!setup(REMOVE_SESSION, ADD_SESSION)) cleanup(REMOVE_SESSION, STOP_SERVICE)
            AUDIO_STOP -> cleanup(REMOVE_SESSION, STOP_SERVICE)
            AUDIO_DESTROY -> cleanup(CANCEL_OBSERVER, REMOVE_SESSION, CANCEL_SCOPE, CLEAR_LISTENER)
            GALLERY_CREATE, GALLERY_START -> {
                val started = setup(MARK_RUNNING, START_FOREGROUND) &&
                    (state and 1 != 0 || setup(START_PROGRESS)) &&
                    (if (event == GALLERY_CREATE) setup(ACQUIRE_WAKE) else state and 2 != 0 || setup(START_PUMP))
                if (!started) cleanup(MARK_STOPPING, CANCEL_PUMP, CANCEL_PROGRESS, RELEASE_WAKE, STOP_FOREGROUND, STOP_SERVICE)
            }
            GALLERY_DRAIN -> {
                cleanup(CLEAR_PUMP)
                if (state == 6 && setup(START_PUMP)) return
                cleanup(MARK_STOPPING, CANCEL_PROGRESS, STOP_FOREGROUND, STOP_LATEST)
            }
            GALLERY_PAUSE -> cleanup(MARK_STOPPING, CANCEL_PROGRESS, CANCEL_PUMP, PAUSE_ALL, STOP_FOREGROUND, STOP_LATEST)
            GALLERY_TIMEOUT -> cleanup(MARK_STOPPING, PAUSE_TIMEOUT, CANCEL_SCOPE, STOP_FOREGROUND, STOP_SERVICE)
            GALLERY_DESTROY -> cleanup(MARK_STOPPING, CANCEL_SCOPE, RELEASE_WAKE)
            DOWNLOAD_CHANGED -> {
                if (!setup(ACK_REQUEST, ACK_QUEUE, if (activeTransfer(state)) POLL else CLEAR_SNAPSHOT)) return
                val handled = when (state) {
                    Download.STATE_FAILED -> setup(ON_FAILED)
                    Download.STATE_COMPLETED -> setup(CLEAR_RETRY, NOTIFY_COMPLETE)
                    else -> true
                }
                if (handled) setup(PROJECT, SIGNAL)
            }
            DOWNLOAD_REMOVED -> cleanup(ACK_REQUEST, CLEAR_SNAPSHOT, FORGET, ON_REMOVED, SIGNAL, SCHEDULE)
            DOWNLOAD_INIT -> {
                if (setup(ADOPT_WAITING, SIGNAL, PROJECT_ALL) && state != 0) setup(POLL)
            }
            DOWNLOAD_PAUSED, DOWNLOAD_REQUIREMENTS -> if (state == 0) setup(SCHEDULE)
            VIDEO_TIMEOUT -> cleanup(PAUSE_TIMEOUT, STOP_SERVICE)
            VIDEO_PAUSED -> if (state == 0) cleanup(STOP_LATEST)
            HANDOFF -> if (!setup(SET_ACTIVITY, ENABLE_CONTROLS, DISABLE_VIDEO, SET_WAKE, START_SERVICE, PUBLISH_REQUEST)) restore()
            RESTORE -> restore()
            RELEASE -> cleanup(STOP_HANDOFF, RELEASE_SESSION, CLEAR_PLAYER)
            IMPORT_DOWNLOAD -> if (state == Download.STATE_QUEUED && !setup(RESERVE_IMPORT, WAIT_FOR_TURN)) cleanup(CLEAR_IMPORT)
            RESERVE_DOWNLOAD -> if (!setup(RESERVE_SLOT, RELEASE_SLOT)) cleanup(CLEAR_SLOT)
            ACKNOWLEDGE_DOWNLOAD -> {
                if (state != Download.STATE_STOPPED) cleanup(CLEAR_SLOT)
                if (state != Download.STATE_QUEUED) cleanup(CLEAR_IMPORT)
            }
            FORGET_DOWNLOAD -> cleanup(CLEAR_SLOT, CLEAR_IMPORT)
            RECHECK_QUEUE -> if (state == 17) setup(ALLOW_DISPATCH)
            AUTO_REFRESH -> if (state and 3 == 0) setup(if (state and 4 == 0) REFRESH_STREAM else NOTIFY_FAILURE)
            MANUAL_RETRY -> if (state == -1 || state == Download.STATE_FAILED || state == Download.STATE_COMPLETED) {
                setup(ALLOW_RETRY)
                if (state == Download.STATE_COMPLETED) setup(DISCARD_SPANS)
            }
            PROJECTED -> setup(SCHEDULE)
        }
    }
}

internal fun driveMedia(event: MediaEvent, state: Int = 0, apply: (MediaEffect) -> Unit) {
    NativeMediaCommands(apply).run(event, state)
}
