package com.raven.app.core.database

import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SettingsKeys
import com.raven.app.core.database.datastore.SettingsPortableBackup
import com.raven.app.core.database.domain.mergeNovelAnnotations
import com.raven.app.core.database.domain.mergeReadingSessions
import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.repository.NovelAnnotationRepository
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v18: settings keys, annotation/session mapping, and backup merge behavior. */
class NovelReadingV18Test {

    @Test
    fun `new settings default and round-trip through the portable backup`() = runTest {
        val defaults = AppSettings()
        assertEquals("SANS", defaults.novelFontFamily)
        assertEquals("SLIDE", defaults.novelPageAnimation)
        assertEquals(1.0f, defaults.audioPlaybackSpeed, 0.001f)
        assertEquals(15, defaults.audioSeekStepSeconds)
        assertEquals(false, defaults.audioEqualizerEnabled)
        assertEquals("[]", defaults.audioEqualizerBands)

        val store = SettingsDataStore(InMemoryPreferencesDataStore())
        store.reader.setNovelFontFamily("serif")
        store.reader.setNovelPageAnimation("fade")
        store.playback.setAudioPlaybackSpeed(1.5f)
        store.playback.setAudioSeekStepSeconds(30)
        store.playback.setAudioEqualizerEnabled(true)
        store.playback.setAudioEqualizerBands("[300,-200]")
        val settings = store.currentSettings()
        assertEquals("SERIF", settings.novelFontFamily)
        assertEquals("FADE", settings.novelPageAnimation)
        assertEquals(1.5f, settings.audioPlaybackSpeed, 0.001f)
        assertEquals(30, settings.audioSeekStepSeconds)
        assertTrue(settings.audioEqualizerEnabled)
        assertEquals("[300,-200]", settings.audioEqualizerBands)

        val restored = SettingsDataStore(InMemoryPreferencesDataStore())
        restored.applyBackupSettings(store.exportPortableSettings(), emptyMap())
        val restoredSettings = restored.currentSettings()
        assertEquals("SERIF", restoredSettings.novelFontFamily)
        assertEquals("FADE", restoredSettings.novelPageAnimation)
        assertEquals(1.5f, restoredSettings.audioPlaybackSpeed, 0.001f)
        assertEquals(30, restoredSettings.audioSeekStepSeconds)
        assertTrue(restoredSettings.audioEqualizerEnabled)
        assertEquals("[300,-200]", restoredSettings.audioEqualizerBands)
    }

    @Test
    fun `every v18 key is portable and out-of-range values clamp on read`() = runTest {
        val v18Keys = listOf(
            SettingsKeys.KEY_AUDIO_PLAYBACK_SPEED,
            SettingsKeys.KEY_AUDIO_SEEK_STEP_SECONDS,
            SettingsKeys.KEY_AUDIO_EQUALIZER_ENABLED,
            SettingsKeys.KEY_AUDIO_EQUALIZER_BANDS,
            SettingsKeys.KEY_NOVEL_FONT_FAMILY,
            SettingsKeys.KEY_NOVEL_PAGE_ANIMATION,
        )
        assertTrue(SettingsPortableBackup.keys.containsAll(v18Keys))

        val restored = SettingsDataStore(InMemoryPreferencesDataStore())
        restored.applyBackupSettings(
            mapOf(
                SettingsKeys.KEY_AUDIO_PLAYBACK_SPEED to "9.0",
                SettingsKeys.KEY_AUDIO_SEEK_STEP_SECONDS to "9999",
            ),
            emptyMap(),
        )
        val settings = restored.currentSettings()
        assertEquals(3.0f, settings.audioPlaybackSpeed, 0.001f)
        assertEquals(120, settings.audioSeekStepSeconds)
    }

    @Test
    fun `annotation sanitizes bounds and keeps null spans and blanks`() {
        val annotation = NovelAnnotation(
            id = 0L,
            siteId = SiteId.of("Example"),
            mediaId = "book",
            chapterId = "  chapter-1 ",
            chapterTitle = "t".repeat(600),
            chapterIndex = -3,
            blockIndex = -1,
            startOffset = -9,
            endOffset = -9,
            textExcerpt = "x".repeat(700),
            note = "   ",
            color = " ",
        )
        val clean = annotation.sanitized()
        assertEquals(SiteId.of("Example"), annotation.siteId)
        assertEquals("chapter-1", clean.chapterId)
        assertEquals(512, clean.chapterTitle.length)
        assertEquals(0, clean.chapterIndex)
        assertEquals(0, clean.blockIndex)
        assertEquals(NovelAnnotation.NO_SPAN, clean.startOffset)
        assertEquals(500, clean.textExcerpt?.length)
        assertNull(clean.note)
        assertNull(clean.color)

        val roundTrip = clean.toEntity().toDomain()
        assertEquals(clean.copy(siteId = roundTrip.siteId), roundTrip)
    }

    @Test
    fun `session clamps and maps to entity without ids`() {
        val session = ReadingSession(
            siteId = SiteId.of("MangaCopy"),
            mediaId = "series-1",
            mediaKind = "comic",
            mediaTitle = "Title",
            startedAt = -5L,
            durationMs = -10L,
            pagesRead = -2,
        ).sanitized()
        assertEquals("COMIC", session.mediaKind)
        assertEquals(0L, session.startedAt)
        assertEquals(0L, session.durationMs)
        assertEquals(0, session.pagesRead)
        val entity = session.toEntity()
        assertEquals("mangacopy", entity.siteId)
        assertEquals(0L, entity.id)
        assertEquals(session, entity.toDomain())
    }

    @Test
    fun `merge keeps local annotation on tie and renumbers incoming-only rows`() {
        val local = listOf(annotation(id = 5L, updatedAt = 100L, note = "local"))
        val incoming = listOf(
            annotation(id = 5L, updatedAt = 100L, note = "incoming-tie"),
            annotation(id = 5L, updatedAt = 200L, note = "incoming-newer"),
            annotation(id = 0L, updatedAt = 50L, note = "incoming-new"),
        )
        val merged = mergeNovelAnnotations(local, incoming)
        assertEquals(2, merged.size)
        assertEquals("incoming-newer", merged.single { it.id == 5L }.note)
        val appended = merged.single { it.id != 5L }
        assertEquals("incoming-new", appended.note)
        assertTrue(appended.id > 5L)
    }

    @Test
    fun `merge deduplicates identical sessions and keeps newest first`() {
        val first = ReadingSession(SiteId.of("a"), "m", "COMIC", "T", startedAt = 100L, durationMs = 10L)
        val second = ReadingSession(SiteId.of("a"), "m", "COMIC", "T", startedAt = 200L, durationMs = 20L)
        val merged = mergeReadingSessions(listOf(first, second), listOf(first, second))
        assertEquals(2, merged.size)
        assertEquals(200L, merged.first().startedAt)
    }

    @Test
    fun `incognito drops implicit writes but explicit user actions bypass it`() = runTest {
        val dao = RecordingAnnotationDao()
        val repository = NovelAnnotationRepository(dao, isIncognito = { true })
        val annotation = NovelAnnotation(
            id = 0L,
            siteId = SiteId.of("a"),
            mediaId = "m",
            chapterId = "c1",
        )
        assertEquals(0L, repository.upsert(annotation))
        assertTrue(dao.rows.isEmpty())
        assertEquals(7L, repository.upsert(annotation, bypassIncognito = true))
        assertEquals(1, dao.rows.size)
    }

    private class RecordingAnnotationDao : NovelAnnotationDao {
        val rows = mutableListOf<com.raven.app.core.database.entity.NovelAnnotationEntity>()
        override fun observeForBook(siteId: String, mediaId: String) = kotlinx.coroutines.flow.flowOf(rows)
        override fun observeRecentForBook(siteId: String, mediaId: String) = kotlinx.coroutines.flow.flowOf(rows)
        override suspend fun getForBook(siteId: String, mediaId: String) = rows
        override suspend fun getAll() = rows
        override suspend fun upsert(entity: com.raven.app.core.database.entity.NovelAnnotationEntity): Long {
            rows += entity
            return 7L
        }
        override suspend fun upsertAll(entities: List<com.raven.app.core.database.entity.NovelAnnotationEntity>) {
            rows += entities
        }
        override suspend fun deleteById(id: Long) {
            rows.removeAll { it.id == id }
        }
        override suspend fun deleteAll() {
            rows.clear()
        }
    }

    @Test
    fun mergeSeparatesDeviceIdsAndReimportIsIdempotent() {
        val local = annotation(1, 100, "A").copy(createdAt = 90)
        val other = local.copy(mediaId = "book-b", note = "B", updatedAt = 200)
        val sameBook = local.copy(createdAt = 95, note = "C")
        val merged = mergeNovelAnnotations(listOf(local), listOf(other, sameBook))
        assertEquals(setOf("A", "B", "C"), merged.map { it.note }.toSet())
        assertEquals(3, merged.distinctBy { it.id }.size)
        assertEquals(merged, mergeNovelAnnotations(merged, listOf(sameBook, other)))
        val fresh = mergeNovelAnnotations(emptyList(), listOf(other.copy(id = 9), local))
        assertEquals(2, fresh.size)
        assertEquals(fresh, mergeNovelAnnotations(fresh, listOf(local, other.copy(id = 9))))
    }

    @Test
    fun reimportPreservesLegacyNotesWithoutCreationTimeOrUsableIds() {
        val local = annotation(1, 10, "local")
        val legacy = listOf(
            annotation(1, 20, "other").copy(mediaId = "different"),
            annotation(0, 30, "first"),
            annotation(0, 40, "second"),
        )
        val merged = mergeNovelAnnotations(listOf(local), legacy)
        assertEquals(4, merged.size)
        assertEquals(merged, mergeNovelAnnotations(merged, legacy.reversed()))
    }

    private fun annotation(id: Long, updatedAt: Long, note: String) = NovelAnnotation(
        id = id,
        siteId = SiteId.of("a"),
        mediaId = "m",
        chapterId = "c1",
        updatedAt = updatedAt,
        note = note,
    )
}
