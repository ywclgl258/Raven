package com.raven.app

import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guard for the shipped site-base artifacts: the pinned base DEX digest and the bundled
 * 40-site catalog must stay valid against the contracts enforced by [SiteCatalogSyncer]
 * and the update server (`deploy/update-server/publish_sites.py`).
 */
class SiteBaseAssetsContractTest {

    private fun index(): JsonObject =
        Json.parseToJsonElement(File("src/main/assets/site-base-index.json").readText()).jsonObject

    @Test fun siteBasePinIsValidLowercaseSha256() {
        val pin = File("site-base.sha256").readText().trim()
        assertTrue("Expected 64 lowercase hex chars", pin.matches(sha256))
    }

    @Test fun siteBaseIndexCoversAllLiveSites() {
        val index = index()
        assertEquals(2, index["schemaVersion"]!!.jsonPrimitive.int)
        assertTrue(index["revision"]!!.jsonPrimitive.long > 0)
        assertTrue(index["workerSha256"]!!.jsonPrimitive.content.matches(sha256))

        val entries = index["entries"]!!.jsonArray.map { it.jsonObject }
        val ids = entries.map { it["id"]!!.jsonPrimitive.content }
        assertEquals("Duplicate site IDs in catalog", ids.size, ids.toSet().size)
        assertEquals(
            "Catalog must cover exactly SiteId.ALL_LIVE",
            SiteId.ALL_LIVE.map { it.value }.toSet(),
            ids.toSet(),
        )

        for (entry in entries) {
            val id = entry["id"]!!.jsonPrimitive.content
            assertEquals(id, "active", entry["status"]!!.jsonPrimitive.content)
            assertTrue(id, entry["version"]!!.jsonPrimitive.long > 0)
            assertTrue(id, entry["sha256"]!!.jsonPrimitive.content.matches(sha256))
            assertTrue(id, entryName.matches(entry["entry"]!!.jsonPrimitive.content))
        }
    }

    private companion object {
        val sha256 = Regex("[0-9a-f]{64}")
        val entryName = Regex("""com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin""")
    }
}
