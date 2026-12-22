package com.raven.app

import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** P4 step 2/3 probe: records the platform SQLite version and compares the semantics the
 * bundled Rust driver relies on (FTS4 MATCH, BINARY text ordering, pragma defaults). */
@RunWith(AndroidJUnit4::class)
class PlatformSqliteProbeAndroidTest {
    @Test
    fun platformSqliteReportsVersionAndMatchesBundledSemantics() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.cacheDir, "p4-sqlite-probe.db")
        file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            fun scalar(sql: String): String? =
                db.rawQuery(sql, null).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

            val version = scalar("SELECT sqlite_version()").orEmpty()
            val foreignKeys = scalar("PRAGMA foreign_keys").orEmpty()
            val journal = scalar("PRAGMA journal_mode").orEmpty()

            db.execSQL("CREATE TABLE ordering_probe (value TEXT NOT NULL)")
            listOf("b", "A", "a", "中", "😀", "").forEach { value ->
                db.execSQL("INSERT INTO ordering_probe (value) VALUES (?)", arrayOf(value))
            }
            val ordered = db.rawQuery("SELECT value FROM ordering_probe ORDER BY value", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            val expected = listOf("", "A", "a", "b", "中", "😀")

            db.execSQL("CREATE VIRTUAL TABLE search_fts USING fts4(title TEXT)")
            db.execSQL("INSERT INTO search_fts (title) VALUES ('overlord')")
            val hits = db.rawQuery("SELECT COUNT(*) FROM search_fts WHERE search_fts MATCH 'overlord'", null).use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            val misses = db.rawQuery("SELECT COUNT(*) FROM search_fts WHERE search_fts MATCH 'berserk'", null).use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            val options = buildList {
                runCatching {
                    db.rawQuery("PRAGMA compile_options", null).use { cursor ->
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
            }
            val ftsOptions = options.filter { it.contains("FTS") }.joinToString(",")
            val message = "version=$version;foreign_keys=$foreignKeys;journal=$journal;" +
                "fts=overlord:$hits,berserk:$misses;ordering=${ordered == expected};ftsOptions=$ftsOptions"
            instrumentation.sendStatus(2, Bundle().apply { putString("ravenSqlite", message) })

            assertEquals(1, hits)
            assertEquals(0, misses)
            assertEquals(expected, ordered)
        } finally {
            db.close()
            file.delete()
        }
    }
}
