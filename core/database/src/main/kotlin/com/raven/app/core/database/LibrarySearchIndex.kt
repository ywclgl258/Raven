package com.raven.app.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.common.RustParsers

internal object LibrarySearchIndex {
    // Decode the entire command list before executing any SQL. After the first statement
    // the caller's Room transaction is the sole recovery boundary, never retry in Kotlin.
    internal enum class Batch(val command: Int, val statements: Int) {
        FROM_8(8, 53), FROM_9(9, 3), FROM_10(10, 101), FROM_11(11, 8),
        INSTALL(12, 42), DROP(13, 42), REBUILD(14, 15),
    }

    internal fun nativeStatements(batch: Batch): List<String>? = RustParsers.request(50, {
        int(batch.command)
    }) {
        require(int() == batch.statements)
        List(batch.statements) { text().also { require(it.isNotBlank()) } }
    }

    private inline fun execute(db: SupportSQLiteDatabase, batch: Batch, fallback: () -> Unit) {
        val statements = nativeStatements(batch) ?: return fallback()
        statements.forEach { db.execSQL(it) }
    }

    fun migrateFrom8(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_8) { KotlinIndex.migrateFrom8(db) }
    fun migrateFrom9(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_9) { KotlinIndex.migrateFrom9(db) }
    fun migrateFrom10(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_10) { KotlinIndex.migrateFrom10(db) }
    fun migrateFrom11(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_11) { KotlinIndex.migrateFrom11(db) }
    fun installTriggers(db: SupportSQLiteDatabase) = execute(db, Batch.INSTALL) { KotlinIndex.installTriggers(db) }
    fun dropTriggers(db: SupportSQLiteDatabase) = execute(db, Batch.DROP) { KotlinIndex.dropTriggers(db) }
    fun rebuildIndex(db: SupportSQLiteDatabase) = execute(db, Batch.REBUILD) { KotlinIndex.rebuildIndex(db) }
}

private object KotlinIndex {
    // Room creates the current (v11) virtual table on fresh installs. Migrations create the
    // historical variant explicitly so every exported schema validates at its own version.
    private const val TOKENIZER = "unicode" + "61"
    private const val CREATE_TABLE_BASE = "CREATE VIRTUAL TABLE IF NOT EXISTS `library_search_fts` USING FTS4(" +
        "`source` TEXT NOT NULL, `site_id` TEXT NOT NULL, `target_id` TEXT NOT NULL, " +
        "`media_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, " +
        "`url` TEXT NOT NULL, `page_number` INTEGER NOT NULL, `position_ms` INTEGER NOT NULL, " +
        "`search_text` TEXT NOT NULL, `sync_key` TEXT NOT NULL, tokenize=$TOKENIZER, " +
        "notindexed=`source`, notindexed=`site_id`, notindexed=`target_id`, notindexed=`media_id`, " +
        "notindexed=`kind`, notindexed=`title`, notindexed=`subtitle`, notindexed=`url`, " +
        "notindexed=`page_number`, notindexed=`position_ms`"

    // v9/v10 exported schemas predate the sync_key notindexed option; MIGRATION_10_11 rebuilds the index.
    private const val CREATE_TABLE_V9 = "$CREATE_TABLE_BASE, prefix=`2,3,4`)"
    private const val CREATE_TABLE_V11 = "$CREATE_TABLE_BASE, notindexed=`sync_key`, prefix=`2,3,4`)"

    private const val INSERT = "INSERT INTO library_search_fts " +
        "(source, site_id, target_id, media_id, kind, title, subtitle, url, page_number, position_ms, search_text, sync_key)"

    private const val REMOTE_URL = "CASE WHEN src.site_id <> 'local' AND " +
        "(src.url LIKE 'https://%' OR src.url LIKE 'http://%') THEN src.url ELSE '' END"

    private val sourceColumn = Regex("src\\.([a-z_]+)")

    // Keep each table's primary key distinct, even when several records point to the same work.
    private data class Source(
        val table: String,
        val key: List<String>,
        val target: String = "src.media_id",
        val site: String = "src.site_id",
        val media: String = "src.media_id",
        val kind: String = "''",
        val title: String = "src.title",
        val subtitle: String = "''",
        val url: String = REMOTE_URL,
        val page: String = "0",
        val position: String = "-1",
        val searchText: String = "$title || ' ' || $subtitle",
    ) {
        // The indexed key uses the source's actual primary key, so VACUUM cannot invalidate it.
        val syncKey = (listOf("hex('$table')") + key.map { "hex(src.$it)" }).joinToString(" || 'x' || ")
        val projection = listOf(
            "'$table'", site, target, media, kind, title, subtitle, url, page, position,
            searchText, syncKey,
        ).joinToString(", ")

        val updateCondition = sourceColumn.findAll(projection).map { it.groupValues[1] }.distinct()
            .joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }
    }

    private val legacySources = listOf(
        Source(
            "favorites", listOf("site_id", "kind", "target_id"),
            target = "src.target_id", media = "src.target_id", kind = "src.kind",
        ),
        Source(
            "watch_progress", listOf("site_id", "media_id"),
            kind = "CASE WHEN src.quality GLOB 'track:[0-9]*' AND substr(src.quality, 7) NOT GLOB '*[^0-9]*' " +
                "THEN 'AUDIO' ELSE 'VIDEO' END",
        ),
        Source(
            "reading_progress", listOf("site_id", "media_id"),
            kind = "src.kind", subtitle = "COALESCE(src.series_title, '')",
        ),
        Source("shelves", listOf("id"), target = "src.id", site = "''", media = "''", title = "src.name", url = "''"),
        Source("smart_shelves", listOf("id"), target = "src.id", site = "''", media = "''", title = "src.name", url = "''"),
        Source("shelf_items", listOf("shelf_id", "site_id", "media_id"), kind = "src.kind"),
        Source("page_bookmarks", listOf("id"), target = "src.id", subtitle = "src.note", page = "src.page"),
        Source("time_bookmarks", listOf("id"), target = "src.id", kind = "'VIDEO'", subtitle = "src.label", position = "src.position_ms"),
        Source("image_favorites", listOf("id"), target = "src.id", title = "src.media_title", url = "''", page = "src.page_index"),
        Source("download_items", listOf("id"), target = "src.id", kind = "src.kind"),
        Source("media_likes", listOf("site_id", "media_id"), kind = "src.kind", subtitle = "src.author_name"),
        Source(
            "tag_translations", listOf("source", "namespace", "raw_slug"),
            target = "src.raw_slug", site = "''", media = "''", title = "src.chinese_name",
            subtitle = "src.raw_slug", url = "''",
        ),
        Source("series_follows", listOf("site_id", "series_id"), target = "src.series_id", media = "src.series_id", kind = "'SERIAL_COMIC'"),
    )

    private val localMetadataSource = Source(
        table = "local_media_metadata",
        key = listOf("local_id"),
        target = "src.local_id",
        site = "'local'",
        media = "src.local_id",
        kind = "'COMIC'",
        title = "COALESCE(src.title, '')",
        subtitle = "COALESCE(src.author, '')",
        url = "''",
        // The tokenizer skips JSON punctuation. This keeps tags searchable on SQLite builds without JSON1.
        searchText = "COALESCE(src.title, '') || ' ' || COALESCE(src.author, '') || ' ' || " +
            "COALESCE(src.series, '') || ' ' || COALESCE(src.language, '') || ' ' || COALESCE(src.tags_json, '')",
    )

    private val allSources: List<Source> = legacySources + localMetadataSource

    fun migrateFrom8(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_TABLE_V9)
        for (source in legacySources) {
            installSource(db, source)
            db.execSQL("$INSERT SELECT ${source.projection} FROM `${source.table}` AS src")
        }
    }

    fun migrateFrom9(db: SupportSQLiteDatabase) {
        installSource(db, localMetadataSource)
    }

    fun migrateFrom10(db: SupportSQLiteDatabase) {
        dropTriggers(db)
        db.execSQL("DROP TABLE IF EXISTS `library_search_fts`")
        db.execSQL(CREATE_TABLE_V11)
        installTriggers(db)
        rebuildIndex(db)
    }

    fun migrateFrom11(db: SupportSQLiteDatabase) {
        val watch = legacySources.first { it.table == "watch_progress" }
        dropSourceTriggers(db, watch)
        installSource(db, watch)
        db.execSQL("DELETE FROM library_search_fts WHERE source = 'watch_progress'")
        db.execSQL("$INSERT SELECT ${watch.projection} FROM watch_progress AS src")
    }

    fun installTriggers(db: SupportSQLiteDatabase) {
        allSources.forEach { installSource(db, it) }
    }

    fun dropTriggers(db: SupportSQLiteDatabase) {
        allSources.forEach { dropSourceTriggers(db, it) }
    }

    private fun dropSourceTriggers(db: SupportSQLiteDatabase, source: Source) {
        val trigger = "library_search_sync_${source.table}"
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_insert")
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_update")
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_delete")
    }

    fun rebuildIndex(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM `library_search_fts`")
        for (source in allSources) {
            db.execSQL("$INSERT SELECT ${source.projection} FROM `${source.table}` AS src")
        }
    }

    private fun installSource(db: SupportSQLiteDatabase, source: Source) {
        val trigger = "library_search_sync_${source.table}"
        val table = "`${source.table}`"
        val insert = "$INSERT VALUES (${source.projection.replace("src.", "NEW.")});"
        fun delete(row: String): String {
            val key = source.syncKey.replace("src.", "$row.")
            return "DELETE FROM library_search_fts WHERE sync_key = $key;"
        }
        // An INSERT OR REPLACE may skip the source's DELETE trigger with recursive triggers off.
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_insert AFTER INSERT ON $table " +
                "BEGIN ${delete("NEW")} $insert END",
        )
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_update AFTER UPDATE ON $table WHEN ${source.updateCondition} " +
                "BEGIN ${delete("OLD")} $insert END",
        )
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_delete AFTER DELETE ON $table " +
                "BEGIN ${delete("OLD")} END",
        )
    }
}
