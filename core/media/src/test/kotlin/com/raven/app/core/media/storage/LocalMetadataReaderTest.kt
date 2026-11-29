package com.raven.app.core.media.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMetadataReaderTest {
    @Test
    fun comicInfoReadsOnlyCatalogFields() {
        val xml = """
            <ComicInfo>
                <Title>Spring Atlas</Title><Writer>Lee</Writer><Series>Atlas</Series>
                <LanguageISO>zh</LanguageISO><Tags>travel, ink</Tags><Genre>nonfiction</Genre>
            </ComicInfo>
        """.trimIndent()
        val metadata = requireNotNull(LocalMetadataReader.read(xml.byteInputStream(), LocalMetadataReader.COMIC_INFO))
        assertEquals("Spring Atlas", metadata.title)
        assertEquals("Lee", metadata.author)
        assertEquals("Atlas", metadata.series)
        assertEquals("zh", metadata.language)
        assertEquals(listOf("travel", "ink", "nonfiction"), metadata.tags)
    }

    @Test
    fun rejectsDocumentTypeDeclarationsAndOversizedJson() {
        val declaration = "<!DOCTYPE ComicInfo><ComicInfo><Title>Example</Title></ComicInfo>"
        assertNull(LocalMetadataReader.read(declaration.byteInputStream(), LocalMetadataReader.COMIC_INFO))
        val lowercaseDecl = "<!doctype comicinfo><ComicInfo><Title>Example</Title></ComicInfo>"
        assertNull(LocalMetadataReader.read(lowercaseDecl.byteInputStream(), LocalMetadataReader.COMIC_INFO))
        val oversized = ByteArray(256 * 1024 + 1).inputStream()
        assertNull(LocalMetadataReader.read(oversized, LocalMetadataReader.INFO_JSON))
    }

    @Test
    fun supportsSingleWrapperFolderCaseInsensitiveAndUtf16() {
        val xml = "<ComicInfo><Title>Night Walk</Title><Writer>Lin</Writer></ComicInfo>"
        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + xml.toByteArray(Charsets.UTF_16LE)
        val parsed = requireNotNull(LocalMetadataReader.read(utf16Le.inputStream(), "Volume01/comicinfo.xml"))
        assertEquals("Night Walk", parsed.title)
        assertEquals("Lin", parsed.author)
    }
}
