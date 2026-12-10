package com.raven.app.core.model

/**
 * Tracks what the user saw and handled inside one recommendation batch.
 *
 * A work that was exposed but neither opened nor explicitly dismissed is a skip: the user moved
 * past it. The tracker is reset whenever a batch is reported, so each batch reports its own skips.
 */
class FeedBatchFeedback {
    private val exposed = LinkedHashMap<String, MediaItem>()
    private val handled = LinkedHashSet<String>()

    /** Marks a work as shown in the current batch. */
    fun onExposed(item: MediaItem) {
        synchronized(exposed) { exposed[item.compositeKey] = item }
    }

    /** Marks a work as opened in the current batch, so it is never reported as skipped. */
    fun onOpened(item: MediaItem) {
        synchronized(exposed) { handled += item.compositeKey }
    }

    /** Marks a work as explicitly dismissed by the user, so it is never reported as skipped. */
    fun onDismissed(item: MediaItem) {
        synchronized(exposed) { handled += item.compositeKey }
    }

    /** Returns the exposed-but-unhandled works of the current batch and resets the tracker. */
    fun drainSkipped(): List<MediaItem> = synchronized(exposed) {
        val skipped = exposed.values.filter { it.compositeKey !in handled }
        exposed.clear()
        handled.clear()
        skipped
    }
}