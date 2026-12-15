package com.raven.app.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkLayoutTest {
    @Test fun defaultsKeepTheHostOrderAndRequiredBlocksSurviveFiltering() {
        val gallery = arrayOf(WorkSection.CHAPTERS, WorkSection.PREVIEWS, WorkSection.COMMENTS, WorkSection.RELATED)
        assertEquals(gallery.toList(), Json.decodeFromString<WorkLayout>("{}").sections(*gallery))
        val selected = WorkLayout(detail = listOf(WorkSection.RELATED, WorkSection.TAGS, WorkSection.COMMENTS))
        assertEquals(listOf(WorkSection.CHAPTERS, WorkSection.RELATED, WorkSection.COMMENTS), selected.sections(*gallery))
        assertEquals(listOf(WorkSection.TAGS), selected.sections(WorkSection.DESCRIPTION, WorkSection.TAGS))
        assertEquals(listOf(WorkSection.TRACKS), selected.sections(WorkSection.TRACKS))
    }

    @Test fun menusCannotInventSettingsOrRemoveAllLocalSettings() {
        val pages = listOf(ReaderSection.TYPOGRAPHY, ReaderSection.THEME, ReaderSection.TTS)
        val mixed = WorkLayout(reader = listOf(ReaderSection.TTS, ReaderSection.FILTER, ReaderSection.THEME))
        assertEquals(listOf(ReaderSection.TTS, ReaderSection.THEME), mixed.settings(pages))
        val invalid = WorkLayout(reader = listOf(ReaderSection.COMMENTS))
        assertEquals(pages, invalid.settings(pages))
        assertEquals(pages, invalid.settings(pages + ReaderSection.COMMENTS))
    }

    @Test fun invalidDeclarationsFailBeforeTheyCanCreateDuplicateLazyKeys() {
        listOf(
            """{"detail":["COMMENTS","COMMENTS"]}""",
            """{"reader":["THEME","THEME"]}""",
            """{"detail":["UNSUPPORTED"]}""",
            """{"menu":{"toolbar":["MODE","MODE"]}}""",
            """{"menu":{"more":["DISPLAY","DISPLAY"]}}""",
            """{"menu":{"left":"NEXT"}}""",
            """{"menu":{"top":["DETAIL","DETAIL"]}}""",
            """{"reader":["CATALOG"]}""",
            """{"discussion":{"previewCount":21}}""",
            """{"discussion":{"previewLines":0}}""",
            """{"discussion":{"detailCount":-1}}""",
        ).forEach { data ->
            assertTrue(runCatching { Json.decodeFromString<WorkLayout>(data) }.isFailure)
        }
    }
}
