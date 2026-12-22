package com.raven.app.core.database

import androidx.room.InvalidationTracker
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * P4 step 3: forwards Rust-committed table names to Room's invalidation machinery.
 *
 * Room 2.8 keeps two observer paths that normally only see writes made through Room's own
 * connection: explicit [InvalidationTracker.Observer] / LiveData observers (observer map) and
 * `createFlow` DAO queries (they collect `ObservedTableVersions`). Both are driven through the
 * pinned Room 2.8.5 internals; revisit when Room is upgraded.
 */
class RustCommitNotifier(private val database: RavenDatabase) {
    private val tracker = database.invalidationTracker
    private val tableIdLookup: Map<*, *>
    private val observedTableVersions: Any
    private val incrementVersions: Method
    private val notifyObserversByTableNames: Method

    init {
        val implementation = field(InvalidationTracker::class.java, "implementation").get(tracker)
        val trigger = checkNotNull(implementation) { "Room invalidation implementation missing" }
        tableIdLookup = checkNotNull(field(trigger.javaClass, "tableIdLookup").get(trigger)) {
            "Room table lookup missing"
        } as Map<*, *>
        observedTableVersions = checkNotNull(field(trigger.javaClass, "observedTableVersions").get(trigger)) {
            "Room observed table versions missing"
        }
        incrementVersions = observedTableVersions.javaClass
            .getDeclaredMethod("increment", Set::class.java)
            .apply { isAccessible = true }
        notifyObserversByTableNames = InvalidationTracker::class.java
            .getMethod("notifyObserversByTableNames\$room_runtime", Set::class.java)
    }

    fun notifyCommitted(tables: Collection<String>) {
        if (tables.isEmpty()) return
        val ids = tables.mapNotNull { tableIdLookup[it.lowercase()] as? Int }.toSet()
        if (ids.isNotEmpty()) {
            incrementVersions.invoke(observedTableVersions, ids)
        }
        notifyObserversByTableNames.invoke(tracker, tables.toSet())
    }

    private companion object {
        fun field(type: Class<*>, name: String): Field =
            type.getDeclaredField(name).apply { isAccessible = true }
    }
}
