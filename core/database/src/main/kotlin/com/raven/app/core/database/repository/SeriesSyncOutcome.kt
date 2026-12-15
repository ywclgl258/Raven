package com.raven.app.core.database.repository

/** Result of applying one serial catalogue answer to the follow that exists at write time. */
sealed interface SeriesSyncOutcome {
    /** The answer was complete and was applied: [newlyDiscovered] chapters entered the inbox. */
    data class Applied(val newlyDiscovered: Int) : SeriesSyncOutcome

    /** Trustworthy list, but the chapters only changed order, so nothing was written. */
    data object Reordered : SeriesSyncOutcome

    /** The site answered with an empty or shortened catalogue; no baseline or inbox write happened. */
    data object CatalogIncomplete : SeriesSyncOutcome

    /** The follow was removed or re-created after the request started; the answer was discarded. */
    data object Rejected : SeriesSyncOutcome
}
