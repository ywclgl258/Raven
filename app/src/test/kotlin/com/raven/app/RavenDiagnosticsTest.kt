package com.raven.app

import android.app.Application
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteErrorType
import com.raven.app.feature.settings.RavenAppInfo
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Covers the platform half of the feedback pipeline in one pass: environment header assembly,
 * anonymous site-error aggregation, snapshot rotation, crash-record detection, and log clearing.
 *
 * [RavenDiagnostics] is a process-wide singleton that captures the first installed context, while
 * Robolectric builds a fresh Application per test method. The scenarios therefore run in a single
 * method so every path is observed against the same context.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RavenDiagnosticsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun install() {
        RavenDiagnostics.install(app, appInfo(), debuggable = true)
        RavenDiagnostics.clear()
    }

    @After
    fun tearDown() {
        RavenDiagnostics.clear()
        crashFile().delete()
    }

    @Test
    fun feedbackPipelineReportsAggregatesAndResets() {
        assertTrue(RavenDiagnostics.isInstalled())
        RavenDiagnostics.install(app, appInfo(), debuggable = false)

        RavenLog.i("RavenDiagnosticsTest", "first entry")
        RavenLog.flush()
        val site = SiteId.ALL_LIVE.first()
        val type = SiteErrorType.entries.first()
        RavenDiagnostics.record(site, type, "img.example.com", 503)
        RavenDiagnostics.record(site, type, "img.example.com", 503)
        RavenDiagnostics.record(site, type, "invalid host", 999)
        RavenDiagnostics.record(site, type, "no-dot-host", null)

        val first = requireNotNull(RavenDiagnostics.snapshot())
        val report = first.readText()

        assertTrue(report.contains("应用版本"))
        assertTrue(report.contains("9.9.9 (42)"))
        assertTrue(report.contains("匿名站点错误统计"))
        assertTrue(report.contains("img.example.com · HTTP 503 · 2"))
        assertTrue("rejected hosts and statuses must degrade to placeholders", report.contains("—"))
        assertFalse("snapshot must not leak a URL scheme", report.contains("://"))
        assertFalse(report.contains("invalid host"))
        assertTrue(RavenDiagnostics.bytes() > 0L)
        assertNotNull(RavenDiagnostics.lastEntryTimestamp())

        val second = requireNotNull(RavenDiagnostics.snapshot())

        assertEquals("only the newest snapshot may survive", 1, second.parentFile?.listFiles()?.size)
        assertFalse("the previous snapshot is deleted before writing", first.exists())
        assertTrue(second.readText().contains("first entry"))

        RavenDiagnostics.setVerbose(true)
        assertTrue(RavenDiagnostics.isVerbose())
        RavenLog.e("RavenDiagnosticsTest", "boom")
        RavenLog.flush()
        assertEquals("RavenDiagnosticsTest: boom", RavenDiagnostics.lastErrorSummary())

        crashFile().apply {
            parentFile?.mkdirs()
            writeText("previous crash")
        }
        assertTrue(RavenDiagnostics.hasCrashRecord())
        assertTrue(requireNotNull(RavenDiagnostics.snapshot()).readText().contains("有（详见诊断报告）"))

        RavenDiagnostics.setVerbose(false)
        assertFalse(RavenDiagnostics.isVerbose())

        RavenDiagnostics.clear()

        assertFalse(RavenDiagnostics.hasCrashRecord())
        assertEquals(0L, RavenDiagnostics.bytes())
        assertNull(RavenDiagnostics.lastErrorSummary())

        RavenDiagnostics.collectProcessExitReasons(app)
        assertFalse(requireNotNull(RavenDiagnostics.snapshot()).readText().contains("上次进程退出分类"))
    }

    private fun crashFile(): File = File(app.filesDir, "diagnostics/crash.log")

    private fun appInfo() = RavenAppInfo(
        versionName = "9.9.9",
        versionCode = 42L,
        isDebug = true,
        packageName = app.packageName,
    )
}
