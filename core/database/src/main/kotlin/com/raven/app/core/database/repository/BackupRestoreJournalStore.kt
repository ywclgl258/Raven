package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import java.util.UUID
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Encodes the settings journal atomically with a Room restore and decodes it for replay.
 *
 * The journal is lenient-only: blobs are written by this class and read after a potential upgrade.
 */
internal class BackupRestoreJournalStore(
    private val dao: BackupRestoreJournalDao?,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    suspend fun pending(): BackupRestoreJournalEntity? =
        transactionRunner.read(Select.RestoreJournal, native = { journal(it) }) { dao?.get() }

    suspend fun clear(restoreId: String) {
        transactionRunner.write(Change.ClearJournal, restoreId) ?: dao?.clear(restoreId)
    }

    suspend fun writeRestoreJournal(payload: RavenBackupPayload, now: Long): String? {
        if (transactionRunner !is RustConnectionTransactionRunner && dao == null) return null
        val restoreId = UUID.randomUUID().toString()
        val entry = BackupRestoreJournalEntity(
            restoreId = restoreId,
            createdAt = now,
            settingsJson = JOURNAL_JSON_ENCODER.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                payload.settings,
            ),
            siteLanguagesJson = JOURNAL_JSON_ENCODER.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                payload.siteLanguages.entries.associate { (siteId, language) -> siteId.value to language.name },
            ),
        )
        transactionRunner.write(Change.PutJournal, restoreId, now, entry.settingsJson, entry.siteLanguagesJson)
            ?: checkNotNull(dao).put(entry)
        return restoreId
    }

    fun toSettingsSnapshot(
        journal: BackupRestoreJournalEntity,
    ): Pair<Map<String, String>, Map<SiteId, ComicLanguage>> {
        val settings = JOURNAL_JSON_ENCODER.decodeFromString(
            MapSerializer(String.serializer(), String.serializer()),
            journal.settingsJson,
        )
        val languagesMap: Map<String, String> = JOURNAL_JSON_ENCODER.decodeFromString(
            MapSerializer(String.serializer(), String.serializer()),
            journal.siteLanguagesJson,
        )
        val languages = languagesMap.mapNotNull { (rawSite, rawLanguage) ->
            val language = ComicLanguage.entries.firstOrNull { it.name == rawLanguage } ?: return@mapNotNull null
            SiteId.of(rawSite) to language
        }.toMap()
        return settings to languages
    }

    private companion object {
        /** Lenient decoder for the journal blobs written by this class only. */
        val JOURNAL_JSON_ENCODER: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
