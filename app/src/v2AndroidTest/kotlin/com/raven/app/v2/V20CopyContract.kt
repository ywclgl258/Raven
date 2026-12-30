package com.raven.app.v2

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.LIBRARY_DATABASE_NAME
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.datastore.PreferenceImportOutcome
import com.raven.app.core.database.datastore.SettingsKeys as V1Keys
import com.raven.app.core.database.datastore.SettingsPreferenceImport
import com.raven.app.core.database.datastore.SqlitePreferenceDataStore
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.RollbackChange
import com.raven.app.shared.bridge.RollbackComparison
import com.raven.app.shared.bridge.ShelfItemKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue

/** Both SQLite engines and the stale DataStore file live below the test's unique cache directory. */
internal suspend fun verifyV20Copy(root: File, scope: CoroutineScope) {
    RustParsers.loadOrThrow()
    val databases = root.resolve("databases")
    val source = databases.resolve(LIBRARY_DATABASE_NAME)
    val preferences = databases.resolve("raven_preferences.db")
    val destination = databases.resolve("raven-v2.db")
    val pb = root.resolve("files/datastore/raven_settings.preferences_pb")
    assertThrows("V21 must not create a missing Android library", Exception::class.java) {
        RavenCoreBridge.open(source.absolutePath).close()
    }
    assertFalse(databases.exists())
    check(databases.mkdirs())
    val old = PreferenceDataStoreFactory.create(scope = scope, produceFile = { pb })
    old.edit {
        it[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "DARK"
        it[stringSetPreferencesKey(V1Keys.KEY_HIDDEN_SITE_IDS)] = setOf("jmcomic")
        it[booleanPreferencesKey(V1Keys.KEY_INCOGNITO_MODE)] = true
    }
    val oldBytes = pb.readBytes()
    startDefaultLibrary(source)
    NativeSqliteConnection.openForCutover(source.absolutePath).use { library ->
        NativeSqliteConnection.open(preferences.absolutePath).use { settings ->
            val imported = SettingsPreferenceImport().importFromFileIfNeeded(settings, pb)
            assertEquals(PreferenceImportOutcome.Imported(3), imported)
            library.walCheckpointTruncate()
            settings.walCheckpointTruncate()
            library.seedV20()
            SqlitePreferenceDataStore(settings).edit {
                it[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "LIGHT"
                it[stringSetPreferencesKey(V1Keys.KEY_HIDDEN_SITE_IDS)] = setOf(" HiToMi ")
                it[booleanPreferencesKey(V1Keys.KEY_INCOGNITO_MODE)] = false
                it[stringSetPreferencesKey(V1Keys.KEY_INCOGNITO_SITE_IDS)] = setOf(" ExHentai ", "EXHENTAI")
                it[stringPreferencesKey("${V1Keys.SITE_LANGUAGE_PREFIX}jmcomic")] = "zh-TW"
            }
            library.assertOriginalV20()
            val before = listOf(source, preferences).flatMap { file ->
                val wal = databases.resolve("${file.name}-wal")
                assertTrue("Missing committed WAL for ${file.name}", wal.length() > 32)
                listOf(file, wal)
            }.associateWith { it.readBytes() }
            val journal = databases.resolve("${source.name}.cutover-journal")
            val originalJournal = journal.takeIf { it.isFile }?.readBytes()
            journal.writeText("SWITCHING")
            assertThrows("Finish Android recovery first", Exception::class.java) {
                RavenCoreBridge.prepareV20Copy(source.absolutePath, destination.absolutePath)
            }
            assertFalse(destination.exists())
            if (originalJournal == null) check(journal.delete()) else journal.writeBytes(originalJournal)
            RavenCoreBridge.prepareV20Copy(source.absolutePath, destination.absolutePath)
            RavenCoreBridge.open(destination.absolutePath).use { copy ->
                assertTrue(copy.isDatastoreV1Migrated())
                assertTrue(LegacyDataStoreImporter.importIfNeeded(pb, old, copy.asLegacySettingsSink()).skippedAlreadyMigrated)
                copy.assertCurrentSnapshot()
                copy.kvPut("copy-proof", "edited")
            }
            assertThrows("Refuse to overwrite an existing v21 database", Exception::class.java) {
                RavenCoreBridge.prepareV20Copy(source.absolutePath, destination.absolutePath)
            }
            RavenCoreBridge.open(destination.absolutePath).use { reopened ->
                assertEquals("edited", reopened.kvGet("copy-proof"))
                reopened.assertCurrentSnapshot()
                reopened.setSiteHidden("hitomi", false)
                assertEquals("274", reopened.searchLibrary("VeiledBook", 10).single().targetId)
            }
            before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        }
    }

    startDefaultLibrary(source)
    NativeSqliteConnection.openForCutover(source.absolutePath).use { it.assertOriginalV20() }
    NativeSqliteConnection.open(preferences.absolutePath).use { settings ->
        assertEquals(PreferenceImportOutcome.UpToDate, SettingsPreferenceImport().importFromFileIfNeeded(settings, pb))
        assertEquals("[\" HiToMi \"]", settings.readPreferences("global", V1Keys.KEY_HIDDEN_SITE_IDS).single().value)
        assertEquals("LIGHT", settings.readPreferences("global", V1Keys.KEY_THEME_MODE).single().value)
    }
    assertArrayEquals(oldBytes, pb.readBytes())
}

/** Exercise two independent bundled SQLite libraries in one Android process. */
internal suspend fun verifyV20WriterGate(root: File) {
    RustParsers.loadOrThrow()
    val directory = root.resolve("databases")
    check(directory.mkdirs())
    val source = directory.resolve(LIBRARY_DATABASE_NAME)
    val preferences = directory.resolve("raven_preferences.db")
    val destination = directory.resolve("raven-v2.db")
    fun begin() = RavenCoreBridge.beginV20Cutover(source.absolutePath, destination.absolutePath)
    fun inspect() = RavenCoreBridge.inspectV20Rollback(source.absolutePath, destination.absolutePath)

    startDefaultLibrary(source)
    NativeSqliteConnection.openForCutover(source.absolutePath).use { it.seedV20() }
    NativeSqliteConnection.open(preferences.absolutePath).use { settings ->
        SqlitePreferenceDataStore(settings).edit {
            it[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "LIGHT"
            it[stringSetPreferencesKey(V1Keys.KEY_HIDDEN_SITE_IDS)] = setOf(" HiToMi ")
            it[stringSetPreferencesKey(V1Keys.KEY_INCOGNITO_SITE_IDS)] = setOf("EXHENTAI")
            it[stringPreferencesKey("${V1Keys.SITE_LANGUAGE_PREFIX}jmcomic")] = "zh-TW"
        }
        assertThrows("Preferences are still in use", Exception::class.java) { begin().close() }
        assertFalse(destination.exists())
    }
    NativeSqliteConnection.openForCutover(source.absolutePath).use {
        assertThrows("Library is still in use", Exception::class.java) { begin().close() }
        assertFalse(destination.exists())
    }

    fun assertDefaultStoresBlocked() {
        assertThrows("Block normal startup", IllegalStateException::class.java) { startDefaultLibrary(source) }
        assertThrows("Block recovery", IllegalStateException::class.java) {
            NativeSqliteConnection.openForCutover(source.absolutePath).close()
        }
        assertThrows("Block preference activation", IllegalStateException::class.java) {
            NativeSqliteConnection.open(preferences.absolutePath).close()
        }
    }

    val before = listOf(source, preferences).associateWith { it.readBytes() }
    begin().use {
        assertDefaultStoresBlocked()
        RavenCoreBridge.open(destination.absolutePath).use { copy ->
            copy.assertCurrentSnapshot()
            copy.kvPut("lease-proof", "verified")
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
    }
    val addedKey = RollbackChange("raven_v2_kv", 1uL, 0uL, 0uL)
    inspect().use { inspection ->
        assertTrue(inspection.v20.isEmpty())
        assertTrue(inspection.shared.isEmpty())
        assertEquals(listOf(addedKey), inspection.v21)
        assertDefaultStoresBlocked()
        assertThrows("Block v21 startup", Exception::class.java) {
            RavenCoreBridge.open(destination.absolutePath).close()
        }
        assertThrows("Block a second inspection", Exception::class.java) { inspect().close() }
    }
    startDefaultLibrary(source)
    NativeSqliteConnection.openForCutover(source.absolutePath).use { library ->
        library.assertOriginalV20()
        assertThrows("Library is still in use", Exception::class.java) { inspect().close() }
        assertEquals(1, library.execute("DELETE FROM watch_progress WHERE site_id='hanime1'"))
    }
    NativeSqliteConnection.open(preferences.absolutePath).use { settings ->
        assertEquals("LIGHT", settings.readPreferences("global", V1Keys.KEY_THEME_MODE).single().value)
        assertThrows("Preferences are still in use", Exception::class.java) { inspect().close() }
        SqlitePreferenceDataStore(settings).edit { it[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "DARK" }
    }
    assertThrows("Never reuse an existing destination", Exception::class.java) { begin().close() }
    startDefaultLibrary(source)
    RavenCoreBridge.open(destination.absolutePath).use { copy ->
        assertEquals("verified", copy.kvGet("lease-proof"))
        assertThrows("V21 is still in use", Exception::class.java) { inspect().close() }
        copy.settingPutString(ImportedSettingsKeys.THEME_MODE, "DARK")
        copy.upsertFavorite(copy.listFavorites().single().copy(title = "Renamed"))
    }

    // Both themes now match one another but differ from their respective baselines.
    val edited = listOf(source, preferences, destination).associateWith { it.readBytes() }
    inspect().use { inspection ->
        assertEquals(
            listOf(
                RollbackChange("preference_values", 0uL, 1uL, 0uL),
                RollbackChange("watch_progress", 0uL, 0uL, 1uL),
            ),
            inspection.v20.sortedBy { it.table },
        )
        assertEquals(
            listOf(
                RollbackChange("app_settings", 0uL, 1uL, 0uL),
                RollbackChange("favorites", 0uL, 1uL, 0uL),
                addedKey,
            ),
            inspection.v21.sortedBy { it.table },
        )
        assertEquals(
            listOf(
                RollbackComparison("favorites", onlyV21 = 1uL),
                RollbackComparison("watch_progress", onlyV20 = 1uL),
            ),
            inspection.shared.sortedBy { it.table },
        )
    }
    edited.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
}

// DatabaseCutover.open is internal to :core:database. Replay its production JNI startup
// command so the default engine installs the Room identity, seed shelf and real FTS triggers.
internal fun startDefaultLibrary(file: File) {
    val handle = checkNotNull(RustParsers.request(569, {
        flag(true)
        text(file.absolutePath)
        text("${file.absolutePath}.cutover-journal")
        text("${file.absolutePath}.cutover-snapshot")
        long(System.currentTimeMillis())
    }) {
        check(flag()) { text() }
        int()
    })
    check(RustParsers.request(553, { int(handle) }) {
        check(flag()) { text() }
        flag()
    } == true)
}

private fun NativeSqliteConnection.seedV20() {
    execute(
        "INSERT INTO favorites VALUES " +
            "('jmcomic','COMIC','123','OpenBook','https://18comic.ink/album/123','',1,'{}')," +
            "('hitomi','COMIC','274','VeiledBook','','',2,'{}')," +
            "('jmcomic','COMIC','351','PrivateBook','','',3,'{}')",
    )
    execute("INSERT INTO watch_progress VALUES ('hanime1','42','','PlaybackProof','',7391,12000,3,0,NULL)")
    execute("INSERT INTO reading_progress VALUES ('jmcomic','123','','ReadingProof','','COMIC',7,19,33,4,0,NULL,NULL,NULL)")
    execute(
        "INSERT INTO shelves (id,name,note,is_pinned,is_system,created_at,modified_at,is_hidden) VALUES " +
            "('open','PublicShelf','',0,0,1,1,0),('hidden','PrivateShelf','',0,0,2,2,1)",
    )
    execute(
        "INSERT INTO shelf_items (shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed) VALUES " +
            "('open','jmcomic','123','','COMIC','OpenBook','',0,1,0)," +
            "('hidden','jmcomic','351','','COMIC','PrivateBook','',0,2,0)",
    )
}

private fun NativeSqliteConnection.assertOriginalV20() {
    assertEquals("up_to_date", bootstrapSchema())
    assertEquals("ok", integrityCheck())
    assertEquals(listOf(listOf(20L)), query("PRAGMA user_version"))
    assertEquals(listOf(listOf(3L)), query("SELECT count(*) FROM favorites"))
    assertEquals(listOf(listOf(7391L)), query("SELECT position_ms FROM watch_progress"))
    assertEquals(listOf(listOf(7L, 33L)), query("SELECT current_page,scroll_offset_px FROM reading_progress"))
    assertEquals(listOf(listOf("351")), query("SELECT media_id FROM shelf_items WHERE shelf_id='hidden'"))
    assertEquals(listOf(listOf("123")), query("SELECT media_id FROM library_search_fts WHERE source='reading_progress'"))
    assertTrue(query("SELECT name FROM sqlite_master WHERE name='app_settings'").isEmpty())
}

private fun RavenCoreBridge.assertCurrentSnapshot() {
    assertEquals(21, healthCheck().dbUserVersion)
    assertEquals("LIGHT", settingGetString(ImportedSettingsKeys.THEME_MODE))
    assertEquals("zh-TW", settingGetString("${V1Keys.SITE_LANGUAGE_PREFIX}jmcomic"))
    assertEquals(setOf("hitomi"), privacySettings().hiddenSiteIds)
    assertTrue(isIncognito("exhentai"))
    assertFalse(isIncognito("jmcomic"))
    val library = librarySnapshot()
    assertEquals("123", library.favorites.single().targetId)
    assertEquals(setOf(ShelfItemKey("jmcomic", "COMIC", "123")), library.shelves.single { it.id == "open" }.itemKeys)
    assertTrue(library.shelves.single { it.id == "hidden" }.let { it.hidden && it.itemKeys.isEmpty() })
    assertTrue(searchLibrary("VeiledBook", 10).isEmpty())
    assertTrue(searchLibrary("PrivateBook", 10).isEmpty())
    assertEquals("123", searchLibrary("OpenBook", 10).single { it.source == "favorites" }.targetId)
    assertEquals(7L, searchLibrary("ReadingProof", 10).single().pageNumber)
    assertEquals(7391L, searchLibrary("PlaybackProof", 10).single().positionMs)
}
