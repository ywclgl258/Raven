package com.raven.app.core.database

import androidx.room.InvalidationTracker

/**
 * P4 step 3: forwards committed table names from the Rust-owned connection to Room's
 * invalidation observers. Room's modification log only tracks writes made through its own
 * connection, so a cut-over writer must publish affected tables explicitly after commit.
 */
class RustCommitNotifier(private val database: RavenDatabase) {
    private val notifyByTableNames: java.lang.reflect.Method =
        InvalidationTracker::class.java.getMethod(
            "notifyObserversByTableNames\$room_runtime",
            Set::class.java,
        )

    fun notifyCommitted(tables: Collection<String>) {
        if (tables.isEmpty()) return
        notifyByTableNames.invoke(database.invalidationTracker, tables.toSet())
    }
}
