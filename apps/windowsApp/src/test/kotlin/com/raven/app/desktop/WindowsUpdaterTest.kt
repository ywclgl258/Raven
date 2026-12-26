package com.raven.app.desktop

import com.raven.app.shared.bridge.port.AppUpdateCheckResult
import com.raven.app.shared.bridge.port.AppUpdateVerifyResult
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsUpdaterTest {
    private val validSha = "a".repeat(64)

    @Test
    fun semverComparisonIsStrict() {
        assertTrue(isSemverNewer("2.0.1", "2.0.0"))
        assertTrue(isSemverNewer("2.1.0", "2.0.9"))
        assertFalse(isSemverNewer("2.0.0", "2.0.0"))
        assertFalse(isSemverNewer("1.9.9", "2.0.0"))
        assertFalse(isSemverNewer("2.0", "1.0.0"))
    }

    @Test
    fun parsesValidManifestAndRejectsUnsafeFields() {
        val validJson = """
            {"schemaVersion":1,"platform":"windows-x64","versionName":"2.1.0","versionCode":201,
             "assetUrl":"https://updates.example/Raven-2.1.0.msi","assetFileName":"Raven-2.1.0.msi",
             "sizeBytes":1024,"sha256":"$validSha","releaseNotes":"Bug fixes"}
        """.trimIndent()
        val parsed = parseWindowsUpdateManifest(validJson)
        assertEquals("2.1.0", parsed.versionName)
        assertEquals(201, parsed.versionCode)
        assertEquals(validSha, parsed.sha256)

        assertFailsWith<IllegalArgumentException> {
            parseWindowsUpdateManifest(validJson.replace("https://", "http://"))
        }
        assertFailsWith<IllegalArgumentException> {
            parseWindowsUpdateManifest(validJson.replace("windows-x64", "android"))
        }
        assertFailsWith<IllegalArgumentException> {
            parseWindowsUpdateManifest(validJson.replace(".msi", ".exe"))
        }
        assertFailsWith<IllegalArgumentException> {
            parseWindowsUpdateManifest(validJson.replace("1024", "9999999999"))
        }
    }

    @Test
    fun verifiesSha256AndSizeAndChecksManifest() = runTest {
        val tmp = Files.createTempFile("raven-update-", ".zip").toFile()
        try {
            val payload = "raven-windows-portable-payload".encodeToByteArray()
            tmp.writeBytes(payload)
            val realSha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

            val json = """
                {"schemaVersion":1,"platform":"windows-x64","versionName":"2.0.1","versionCode":2,
                 "assetUrl":"https://updates.example/Raven.zip","assetFileName":"Raven.zip",
                 "sizeBytes":${payload.size},"sha256":"$realSha","releaseNotes":"Test"}
            """.trimIndent()
            val updater = WindowsDesktopUpdater { json }

            val check = updater.checkForUpdate("https://updates.example/latest.json", "2.0.0", 1)
            assertTrue(check is AppUpdateCheckResult.UpdateAvailable)
            assertEquals("2.0.1", check.release.versionName)

            val upToDate = updater.checkForUpdate("https://updates.example/latest.json", "2.0.1", 2)
            assertEquals(AppUpdateCheckResult.UpToDate, upToDate)

            val ok = updater.verifyDownloadedArtifact(tmp.absolutePath, realSha, payload.size.toLong())
            assertTrue(ok is AppUpdateVerifyResult.Verified)

            val badSize = updater.verifyDownloadedArtifact(tmp.absolutePath, realSha, payload.size.toLong() + 1)
            assertTrue(badSize is AppUpdateVerifyResult.Rejected)

            tmp.writeBytes("tampered!".encodeToByteArray())
            val badSha = updater.verifyDownloadedArtifact(tmp.absolutePath, realSha, "tampered!".length.toLong())
            assertTrue(badSha is AppUpdateVerifyResult.Rejected)
        } finally {
            tmp.delete()
        }
    }
}
