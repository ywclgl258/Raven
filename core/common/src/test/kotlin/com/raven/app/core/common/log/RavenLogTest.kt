package com.raven.app.core.common.log

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RavenLogTest {
    @Before
    fun setUp() {
        RavenLog.resetForTest()
        LogClock.setForTest { 1_700_000_000_000 }
        Thread.setDefaultUncaughtExceptionHandler(null)
    }

    @After
    fun tearDown() {
        RavenLog.resetForTest()
        LogClock.setForTest(null)
        Thread.setDefaultUncaughtExceptionHandler(null)
    }

    @Test
    fun infoAndAboveAreCapturedWhileDebugNeedsVerbose() {
        RavenLog.d("Tag", "debug line")
        RavenLog.i("Tag", "info line")
        assertEquals(1, RavenLog.snapshot().size)

        RavenLog.setVerbose(true)
        RavenLog.d("Tag", "debug line")
        assertEquals(2, RavenLog.snapshot().size)
        assertEquals("Tag", RavenLog.snapshot().last().tag)
    }

    @Test
    fun ringBufferDropsOldestEntries() {
        val capacity = RavenLog.DEFAULT_RING_CAPACITY
        repeat(capacity + 25) { index -> RavenLog.i("Tag", "event $index") }
        val snapshot = RavenLog.snapshot()
        assertEquals(capacity, snapshot.size)
        assertEquals("event 25", snapshot.first().message)
        assertEquals("event ${capacity + 24}", snapshot.last().message)
    }

    @Test
    fun secretsAreRedactedBeforeTheyReachASink() {
        val captured = mutableListOf<String>()
        RavenLog.addSink { entry -> captured.add(entry.message + (entry.throwable ?: "")) }
        val secretToken = "tk_live_" + "9f2ab9c1d4"
        val secretSession = "sess_" + "7c1d2e3f4a5b6c7d"
        val secretJwt = "JwtHead" + "erValue" + ".payloadpart" + ".signaturepart"
        RavenLog.w(
            "Auth",
            "GET https://api.example/v1/items?token=$secretToken&page=2 Cookie: $secretSession; " +
                "Authorization: Bearer $secretJwt",
        )
        RavenLog.e("Auth", "login failed password=" + "hunter2")
        val joined = captured.joinToString("\n")
        assertFalse(joined.contains(secretToken))
        assertFalse(joined.contains(secretSession))
        assertFalse(joined.contains("payloadpart"))
        assertFalse(joined.contains("hunter2"))
        assertTrue(joined.contains("[redacted]"))
        assertFalse(joined.contains("page=2"))
        assertFalse(joined.contains("/v1/items"))
        assertTrue(joined.contains("https://api.example"))
    }

    @Test
    fun reportPutsErrorsFirstAndKeepsTimeline() {
        RavenLog.i("Download", "queued 3 items")
        RavenLog.e("Download", "CDN 403", IllegalStateException("blocked"))
        RavenLog.i("Reader", "chapter 4 opened")
        val report = RavenLog.report(mapOf("版本" to "0.9.2"))
        val errorIndex = report.indexOf("CDN 403")
        val timelineIndex = report.indexOf("事件时间线")
        assertTrue(errorIndex in 1 until timelineIndex)
        assertTrue(report.contains("版本: 0.9.2"))
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("chapter 4 opened"))
    }

    @Test
    fun crashSinkKeepsErrorsAndIgnoresInfo() {
        val dir = Files.createTempDirectory("raven-log").toFile()
        val sink = CrashFileSink(File(dir, "crash.log"))
        RavenLog.addSink(sink)
        RavenLog.i("Tag", "not a crash")
        RavenLog.e("Tag", "boom", IllegalArgumentException("bad state"))
        val text = sink.tail()
        assertTrue(text.contains("boom"))
        assertTrue(text.contains("IllegalArgumentException"))
        assertFalse(text.contains("not a crash"))
        dir.deleteRecursively()
    }

    @Test
    fun rollingFileRotatesAndKeepsPreviousSession() {
        val dir = Files.createTempDirectory("raven-log").toFile()
        val sink = LogFileSink(File(dir, "raven.log"), maxBytes = 400)
        RavenLog.addSink(sink)
        repeat(30) { index -> RavenLog.i("Tag", "line $index " + "x".repeat(40)) }
        sink.flush()
        assertTrue(File(dir, "raven.log.1").isFile)
        assertTrue(sink.tail(4_000).contains("line 29"))
        dir.deleteRecursively()
    }

    @Test
    fun diagnosticsWritesUploadableReport() {
        val dir = Files.createTempDirectory("raven-diag").toFile()
        val diagnostics = Diagnostics(
            timelineFile = File(dir, "raven.log"),
            crashFile = File(dir, "crash.log"),
            header = { mapOf("包名" to "com.raven.app", "设备" to "Pixel") },
        )
        diagnostics.install()
        RavenLog.e("Player", "codec init failed", RuntimeException(
            "https://site.test/private-path?extra=secret-query\nwrapped exception search terms",
            IllegalArgumentException("/private/download"),
        ).apply { stackTrace = emptyArray() })
        val text = diagnostics.writeSnapshot(File(dir, "report.txt")).readText()
        assertTrue(text.contains("Raven 诊断报告"))
        assertTrue(text.contains("包名: com.raven.app"))
        assertTrue(text.contains("codec init failed"))
        assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException"))
        assertFalse(text.contains("private-path"))
        assertFalse(text.contains("secret-query"))
        assertFalse(text.contains("wrapped exception"))
        assertFalse(text.contains("private/download"))
        assertTrue(text.contains("日志文件尾部"))
        assertNotNull(diagnostics.lastErrorSummary())
        diagnostics.clear()
        assertTrue(RavenLog.snapshot().isEmpty())
        assertEquals(null, diagnostics.lastErrorSummary())
        assertEquals(0L, diagnostics.bytes())
        val cleared = diagnostics.writeSnapshot(File(dir, "report.txt")).readText()
        assertFalse(cleared.contains("codec init failed"))
        dir.deleteRecursively()
    }

    @Test
    fun crashRecorderIsInstalledOnce() {
        assertTrue(CrashRecorder.install())
        assertFalse(CrashRecorder.install())
        assertTrue(CrashRecorder.isInstalled())
    }

    @Test
    fun reportRedactsPrivateDataInLegacyCrashTailAndHeaders() {
        val legacyCrash = """
            legacy crash started
            -----BEGIN PRIVATE KEY-----
            synthetic-key-body
            -----END PRIVATE KEY-----
            requested /reader/chapter-a
            Search query: synthetic search phrase
            legacy crash ended
        """.trimIndent()
        val report = RavenLog.report(
            header = mapOf("Origin" to "https://preview.example.invalid:8443/hidden#history"),
            crashTail = legacyCrash,
        )

        assertTrue(report.contains("Origin: https://preview.example.invalid:8443\n"))
        assertTrue(report.contains("legacy crash started"))
        assertTrue(report.contains("legacy crash ended"))
        assertTrue(report.contains("[redacted](private key)"))
        val privateValues = listOf("synthetic-key-body", "chapter-a", "synthetic search phrase", "/hidden", "#history")
        for (privateText in privateValues) {
            assertFalse(report.contains(privateText))
        }
    }

    @Test
    fun redactMultilinePreservesNewestTailAndRedactsMultiCookieHeaders() {
        val oldPrefix = "old-line ".repeat(700)
        val tailSecret = "Cookie: a=1; sid=short123; long=abcdefghijklmnopqrstuvwxyz\n" +
            "recent crash line at tail"
        val redacted = LogRedactor.redactMultiline("$oldPrefix\n$tailSecret", maxTailChars = 500)
        assertTrue(redacted.contains("recent crash line at tail"))
        assertFalse(redacted.contains("short123"))
        assertFalse(redacted.contains("abcdefghijklmnopqrstuvwxyz"))
        assertTrue(redacted.contains("Cookie: [redacted]"))
    }

    @Test
    fun logRedactorHandlesEmptyMultilineInvalidUrlAndCookieNames() {
        assertEquals("", LogRedactor.redactMultiline(""))
        assertEquals("plain", LogRedactor.redactMultiline("plain", maxTailChars = 0))
        assertEquals("[redacted]", LogRedactor.redactUrl("http://[::1"))
        assertEquals("[redacted]", LogRedactor.redactUrl("/relative/path"))
        assertEquals("a, b, c", LogRedactor.cookieNames("a=1; b=2\n c=3; "))
        assertEquals("", LogRedactor.cookieNames("  ; \n "))
    }
}
