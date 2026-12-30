package com.raven.app.shared.bridge

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uniffi.raven_core.CoreFfiException

internal const val ROOM_V20_SCHEMA = "com.raven.app.core.database.RavenDatabase/20.json"

internal data class RollbackSample(
    val prepareMs: Long,
    val inspectMs: Long,
    val sourceBytes: Long,
    val copyBytes: Long,
)

private fun expectBlocked(attempt: () -> Unit) {
    try {
        attempt()
    } catch (denied: CoreFfiException) {
        return
    }
    error("Conflicting access succeeded during rollback inspection")
}

private fun libraryStatements(schema: String): List<String> = buildList {
    val database = Json.parseToJsonElement(schema).jsonObject.getValue("database").jsonObject
    check(database.getValue("version").jsonPrimitive.content == "20")
    database.getValue("entities").jsonArray.forEach { entry ->
        val entity = entry.jsonObject
        val table = entity.getValue("tableName").jsonPrimitive.content
        fun addDdl(template: String) = add(template.replace("\${TABLE_NAME}", table))
        addDdl(entity.getValue("createSql").jsonPrimitive.content)
        entity["indices"]?.jsonArray?.forEach { addDdl(it.jsonObject.getValue("createSql").jsonPrimitive.content) }
    }
    database.getValue("setupQueries").jsonArray.forEach { add(it.jsonPrimitive.content) }
    add("PRAGMA user_version=20")
    add(
        """WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<10000)
           INSERT INTO watch_progress SELECT 'hanime1',cast(i AS TEXT),'','Clip','',i,45000,8,0,'720p' FROM n""",
    )
}

/** The two platforms use their native SQLite fixture writer and the same Rust engine. */
internal fun verifyRollbackInspection(
    root: File,
    schema: String,
    execute: (File, List<String>) -> Unit,
): RollbackSample {
    val directory = root.resolve("databases")
    check(directory.mkdir())
    val library = directory.resolve("raven.db")
    val preferences = directory.resolve("raven_preferences.db")
    val copy = directory.resolve("raven-v2.db")
    fun inspect() = RavenCoreBridge.inspectV20Rollback(library.absolutePath, copy.absolutePath)
    execute(library, libraryStatements(schema))
    execute(
        preferences,
        listOf(
            """CREATE TABLE preference_values (
               scope TEXT NOT NULL, key TEXT NOT NULL, type TEXT NOT NULL, value TEXT NOT NULL,
               updated_at INTEGER NOT NULL, PRIMARY KEY(scope,key))""",
        ),
    )
    val start = System.nanoTime()
    val lease = RavenCoreBridge.beginV20Cutover(library.absolutePath, copy.absolutePath)
    val preparing = (System.nanoTime() - start) / 1_000_000
    lease.use { expectBlocked { inspect().close() } }
    inspect().use {
        check(it.v20.isEmpty() && it.v21.isEmpty() && it.shared.isEmpty())
        expectBlocked { RavenCoreBridge.open(copy.absolutePath).close() }
    }
    RavenCoreBridge.open(copy.absolutePath).use {
        it.kvPut("checkpoint", "kept")
        expectBlocked { inspect().close() }
    }
    val sameEdit = "UPDATE watch_progress SET title='Agreed' WHERE media_id='22'"
    execute(library, listOf(
        "DELETE FROM watch_progress WHERE media_id IN ('20','23')",
        "UPDATE watch_progress SET title='Renamed' WHERE media_id='21'",
        sameEdit,
    ))
    execute(copy, listOf(
        "UPDATE watch_progress SET title='Edited' WHERE media_id IN ('21','23')",
        "DELETE FROM watch_progress WHERE media_id='24'",
        sameEdit,
    ))
    val reading = System.nanoTime()
    val inspection = inspect()
    val inspecting = (System.nanoTime() - reading) / 1_000_000
    inspection.use { report ->
        check(report.v20 == listOf(RollbackChange("watch_progress", 0uL, 2uL, 2uL)))
        check(report.v21.sortedBy { it.table } == listOf(
            RollbackChange("raven_v2_kv", 1uL, 0uL, 0uL),
            RollbackChange("watch_progress", 0uL, 3uL, 1uL),
        ))
        check(report.shared.single() == RollbackComparison(
            table = "watch_progress",
            onlyV20 = 1uL,
            onlyV21 = 1uL,
            sameResult = 1uL,
            differentWrites = 1uL,
            deleteVsWrite = 1uL,
        ))
    }
    RavenCoreBridge.open(copy.absolutePath).use { check(it.kvGet("checkpoint") == "kept") }
    return RollbackSample(preparing, inspecting, library.length(), copy.length())
}
