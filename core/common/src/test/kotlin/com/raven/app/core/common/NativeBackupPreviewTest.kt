package com.raven.app.core.common

import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeBackupPreviewTest {
    @Test
    fun closingSensitiveFieldErasesOnlyItsPayloadAndPreservesFollowingFields() {
        val frame = requireNotNull(RustParsers.encodePacket {
            bytes(byteArrayOf(1, 2, 3))
            int(42)
        })
        assertNull(RustParsers.decodeFrame(0, frame) { sensitiveStream(2) })
        val next = RustParsers.decodeFrame(0, frame) {
            sensitiveStream(3).use { assertEquals(listOf<Byte>(1, 2, 3), it.readBytes().toList()) }
            int()
        }
        assertEquals(42, next)
        assertEquals(listOf<Byte>(0, 0, 0), frame.slice(4..6))
    }

    @Test
    fun previewCanBeReadRepeatedlyUntilReleased() {
        val payload = RavenBackupPayload(
            exportedAt = 1234,
            shelves = List(300) { Shelf("s$it", "书架 $it") },
        )
        val wire = checkNotNull(RustParsers.cryptoRequest(761, {
            text("RVNBK01\u0000")
            bytes(ByteArray(16))
            bytes(ByteArray(12))
            int(10)
            text("fixture")
            text(Json.encodeToString(RavenBackupPayload.serializer(), payload))
        }) { check(flag()); bytes() })

        fun open(validate: Boolean) = NativeBackupPreview.open({
            int(0)
            int(0)
            bytes(wire)
            int(10)
            text("fixture")
        }, { error("Preview failed with code $it") }) { _, metadata, pages ->
            assertEquals(payload.exportedAt, metadata.exportedAt)
            if (validate) pages("shelves").flatMap { it.shelves }.toList() else emptyList()
        }

        assertThrows(IllegalArgumentException::class.java) { open(false) }
        val (preview, shelves) = open(true)
        preview.use {
            assertEquals(payload.shelves, shelves)
            assertEquals(payload, it.materialize())
            assertEquals(payload, it.materialize())
        }
        preview.close()
        assertThrows(IllegalStateException::class.java) { preview.materialize() }
    }

    @Test
    fun portableSiteSettingsAcceptLegacyCsvButRejectMalformedPrivacyLists() {
        val expected = listOf(SiteId.of("r34v"), SiteId.of("hanime1"))
        assertEquals(expected, PortableSiteIds.decodeOrNull("""["r34v","hanime1"]"""))
        assertEquals(expected, PortableSiteIds.decodeOrNull(""" "r34v", ,hanime1 """))
        assertEquals(emptyList<SiteId>(), PortableSiteIds.decodeOrNull(null))
        assertNull(PortableSiteIds.decodeOrNull("[broken"))
        assertNull(PortableSiteIds.decodeOrNull("invalid id"))
        PortableSiteIds.requireValid(mapOf("hidden_site_ids" to "[]"))
        assertThrows(IllegalArgumentException::class.java) {
            PortableSiteIds.requireValid(mapOf("incognito_site_ids" to "[broken"))
        }
    }
}
