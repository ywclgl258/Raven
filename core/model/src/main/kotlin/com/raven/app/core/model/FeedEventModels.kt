package com.raven.app.core.model

/**
 * Locally recorded feed interactions.
 *
 * These rows never leave the device: they are excluded from the encrypted backup payload and are
 * pruned by the rolling retention cleanup in the feed-event repository.
 */
object FeedEventKind {
    /** The work was exposed to the user inside a recommendation feed. */
    const val IMPRESSION: String = "IMPRESSION"
    /** The user explicitly asked to see less of the work. */
    const val SKIP: String = "SKIP"
    /** The work was scrolled past without being opened; weaker than an explicit skip. */
    const val PASS: String = "PASS"
    /** The user explicitly asked to stop seeing the work. */
    const val BLOCK: String = "BLOCK"
}

/** One recorded feed interaction for a single work. */
data class FeedEvent(
    val siteId: SiteId,
    val mediaId: String,
    val kind: String = FeedEventKind.IMPRESSION,
    val occurredAt: Long = 0L,
)