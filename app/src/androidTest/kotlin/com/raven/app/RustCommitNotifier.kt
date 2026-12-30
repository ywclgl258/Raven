package com.raven.app

import androidx.room.InvalidationTracker
import com.raven.app.core.database.RavenDatabase
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Test-only helper for P4 Room/Rust comparison drills: forwards Rust-committed table names to
 * Room's invalidation machinery when Room stays open alongside a Rust writer in tests.
 * Production cutover never opens Room and uses `RustTableInvalidationBus` directly.
 */
internal class RustCommitNotifier(private val database: RavenDatabase) {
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
        // WorkManager's Room and the standalone fixture use different Kotlin module suffixes.
        notifyObserversByTableNames = InvalidationTracker::class.java.declaredMethods.single {
            it.name.substringBefore('$') == "notifyObserversByTableNames" &&
                it.parameterTypes.contentEquals(arrayOf(Set::class.java))
        }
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
