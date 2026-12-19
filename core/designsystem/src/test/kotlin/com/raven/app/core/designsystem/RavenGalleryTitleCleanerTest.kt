package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.resolveGalleryCardCaption
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class RavenGalleryTitleCleanerTest {

    private fun sampleItem(
        title: String,
        author: AuthorRef? = null,
        language: String? = null,
        views: Long? = null,
        dateLabel: String? = null,
    ): MediaItem = MediaItem(
        siteId = SiteId("demo"),
        id = "1",
        url = "https://example.com/1",
        kind = MediaKind.COMIC,
        title = title,
        author = author,
        language = language,
        views = views,
        dateLabel = dateLabel,
    )

    @Test
    fun `extracts circle creator and strips bilingual pipe and trailing scanlation tags`() {
        val item1 = sampleItem(
            title = "[Airandou] Imouto ni 100-kai Nakadashi Shinai to Derarenai Heya | Stuck in a Room With Your Sister",
        )
        val caption1 = resolveGalleryCardCaption(item1)
        assertEquals("Imouto ni 100-kai Nakadashi Shinai to Derarenai Heya", caption1.title)
        assertEquals("Airandou", caption1.metadataLine)

        val item2 = sampleItem(
            title = "(C104) [Donaora] Kinpatsu no Hitozuma, Jii ni Hame Rare [English] [cufreescans]",
            language = "English",
        )
        val caption2 = resolveGalleryCardCaption(item2, badgeText = "English")
        assertEquals("Kinpatsu no Hitozuma, Jii ni Hame Rare", caption2.title)
        assertEquals("Donaora", caption2.metadataLine)
    }

    @Test
    fun `prefers CJK localized pipe segment and preserves plain titles untouched`() {
        val localized = sampleItem(
            title = "[中国翻訳] [Ringoya (Alp)] Otaku Tomodachi | 阿宅朋友的秘密 [DL版]",
        )
        val localizedCaption = resolveGalleryCardCaption(localized)
        assertEquals("阿宅朋友的秘密", localizedCaption.title)
        assertEquals("Ringoya (Alp)", localizedCaption.metadataLine)

        val plain = sampleItem(
            title = "鬼灭之刃 无限城篇",
            author = AuthorRef(id = "a1", name = "吾峠呼世晴"),
            views = 15_000,
        )
        val plainCaption = resolveGalleryCardCaption(plain)
        assertEquals("鬼灭之刃 无限城篇", plainCaption.title)
        assertEquals("吾峠呼世晴 · 15K 次", plainCaption.metadataLine)

        val bracketOnly = sampleItem(
            title = "[Unknown]",
            author = AuthorRef(id = "a2", name = "makibe kataru"),
            dateLabel = "2026-06-19 13:58:00-05",
        )
        val bracketCaption = resolveGalleryCardCaption(bracketOnly)
        assertEquals("[Unknown]", bracketCaption.title)
        assertEquals("makibe kataru · 2026-06-19", bracketCaption.metadataLine)
    }
}
