package com.raven.app

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import android.util.Xml
import com.raven.app.core.common.log.Diagnostics
import com.raven.app.core.common.log.LogClock
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.DownloadFailureLedger
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.network.SiteErrorType
import com.raven.app.feature.settings.FeedbackDiagnosticSource
import com.raven.app.feature.settings.RavenAppInfo
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/**
 * Android supplies the environment header and owns the lifetime of diagnostic snapshots.
 *
 * Install order matters. [install] must run in `Application.onCreate` before anything else logs so a
 * crash during startup is still recorded.
 */
object RavenDiagnostics : FeedbackDiagnosticSource, SiteErrorReporter {
    private val snapshotLock = Any()
    private val siteErrors = AnonymousSiteErrorCounts()

    @Volatile
    private var diagnostics: Diagnostics? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var installedAtElapsedMs: Long = 0L

    @Volatile
    private var exitReasonsSummary: String? = null

    fun install(context: Context, info: RavenAppInfo, debuggable: Boolean) {
        if (diagnostics != null) return
        installedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, "diagnostics")
        migrateRedactedLogs(appContext, dir)
        val engine = Diagnostics(
            timelineFile = File(dir, "raven.log"),
            crashFile = File(dir, "crash.log"),
            header = { environmentHeader(appContext, info) },
            verboseByDefault = debuggable,
        )
        engine.install()
        this.appContext = appContext
        this.diagnostics = engine
        RavenLog.i(TAG, "diagnostics installed version=${info.versionName} (${info.versionCode})")
    }

    private fun migrateRedactedLogs(context: Context, dir: File) {
        val marker = File(context.noBackupFilesDir, "redacted_logs")
        val legacy = File(context.dataDir, "shared_prefs/raven_diagnostics.xml")
        val hasLegacy = legacy.exists() || File("${legacy.path}.bak").exists()
        if (marker.exists()) {
            if (hasLegacy) removeLegacyDiagnostics(context)
            return
        }
        val alreadyRedacted = try {
            hasLegacy && readRedactionFlag(legacy)
        } catch (error: IOException) {
            RavenLog.w(TAG, "Cannot read legacy log marker", error)
            false
        } catch (error: XmlPullParserException) {
            RavenLog.w(TAG, "Invalid legacy log marker", error)
            false
        }
        if (!alreadyRedacted) {
            val remaining = listOf("raven.log", "raven.log.1", "crash.log")
                .map { File(dir, it) }
                .filter { it.exists() && !it.delete() }
            if (remaining.isNotEmpty()) {
                RavenLog.w(TAG, "Could not remove all legacy logs")
                return
            }
        }
        // This dedicated legacy file also held install_id. Never copy it to the new marker.
        try {
            marker.createNewFile()
            if (hasLegacy) removeLegacyDiagnostics(context)
        } catch (error: IOException) {
            RavenLog.w(TAG, "Cannot save log redaction marker", error)
        }
    }

    private fun removeLegacyDiagnostics(context: Context) {
        if (!context.deleteSharedPreferences("raven_diagnostics")) {
            RavenLog.w(TAG, "Could not remove legacy diagnostics preferences")
        }
    }

    private fun readRedactionFlag(file: File): Boolean {
        return AtomicFile(file).openRead().use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, "UTF-8")
            parser.nextTag()
            parser.require(XmlPullParser.START_TAG, null, "map")
            var redacted = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "boolean" &&
                    parser.getAttributeValue(null, "name") == "redacted_logs"
                ) redacted = parser.getAttributeValue(null, "value") == "true"
            }
            redacted
        }
    }

    fun isInstalled(): Boolean = diagnostics != null

    override fun record(siteId: SiteId, type: SiteErrorType, mirrorHost: String?, httpStatus: Int?) {
        siteErrors.record(siteId, type, mirrorHost, httpStatus)
    }

    override fun snapshot(): File? = synchronized(snapshotLock) {
        val engine = diagnostics ?: return@synchronized null
        val context = appContext ?: return@synchronized null
        var target: File? = null
        try {
            val directory = snapshotDirectory(context).apply { mkdirs() }
            // Old snapshots are only pruned when a new report is requested, not on the startup path.
            directory.listFiles()?.forEach { it.delete() }
            val file = File.createTempFile("raven-diagnostics-", ".txt", directory)
            target = file
            engine.writeSnapshot(file)
        } catch (error: java.io.IOException) {
            target?.delete()
            RavenLog.w(TAG, "写入诊断报告失败", error)
            null
        }
    }

    override fun bytes(): Long = diagnostics?.bytes() ?: 0L

    override fun isVerbose(): Boolean = RavenLog.isVerbose()

    override fun setVerbose(enabled: Boolean) {
        RavenLog.setVerbose(enabled)
        RavenLog.i(TAG, if (enabled) "verbose logging enabled" else "verbose logging disabled")
    }

    override fun lastErrorSummary(): String? = diagnostics?.lastErrorSummary()

    override fun hasCrashRecord(): Boolean {
        val context = appContext ?: return false
        return File(context.filesDir, "diagnostics/crash.log").let { it.isFile && it.length() > 0L }
    }

    override fun processExitSummary(): String? = exitReasonsSummary

    /**
     * Reads the OS exit history (API 30+) and keeps only reason categories and counts.
     * No descriptions, stack traces, URLs, or request data are stored.
     */
    fun collectProcessExitReasons(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val manager = context.applicationContext.getSystemService(android.app.ActivityManager::class.java)
            ?: return
        val reasons = runCatching {
            manager.getHistoricalProcessExitReasons(context.applicationContext.packageName, 0, EXIT_HISTORY_LIMIT)
        }.onFailure { RavenLog.w(TAG, "Unable to read process exit reasons", it) }
            .getOrNull()
            .orEmpty()
        if (reasons.isEmpty()) return
        val counts = reasons
            .groupingBy { exitReasonLabel(it.reason) }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .joinToString(" · ") { (label, count) -> "$label $count" }
        val latestAbnormal = reasons
            .filter { it.reason in ABNORMAL_EXIT_REASONS }
            .maxByOrNull { it.timestamp }
        exitReasonsSummary = if (latestAbnormal != null) {
            "$counts\n最近异常：${exitReasonLabel(latestAbnormal.reason)} · ${LogClock.iso(latestAbnormal.timestamp)}"
        } else {
            counts
        }
    }

    private fun exitReasonLabel(reason: Int): String = when (reason) {
        android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
        android.app.ApplicationExitInfo.REASON_CRASH,
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
        -> "崩溃"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "低内存"
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "用户结束"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "信号终止"
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "正常退出"
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "初始化失败"
        android.app.ApplicationExitInfo.REASON_OTHER -> "其他"
        else -> "未知"
    }

    /** Clears app-managed diagnostic data, including any unused upload snapshots. */
    fun clear() = synchronized(snapshotLock) {
        diagnostics?.clear()
        siteErrors.clear()
        DownloadFailureLedger.clear()
        appContext?.let { snapshotDirectory(it).deleteRecursively() }
        Unit
    }

    private fun environmentHeader(context: Context, info: RavenAppInfo): Map<String, String> = buildMap {
        put("应用版本", "${info.versionName} (${info.versionCode})")
        put("包名", info.packageName)
        put("构建类型", if (info.isDebug) "debug" else "release")
        put("设备", "${Build.MANUFACTURER} ${Build.MODEL}")
        put("Android", "${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}")
        put("ABI", Build.SUPPORTED_ABIS?.joinToString(",").orEmpty())
        put("语言", Locale.getDefault().toLanguageTag())
        put("时区", java.util.TimeZone.getDefault().id)
        put("屏幕", context.resources.displayMetrics.let { "${it.widthPixels}x${it.heightPixels} @${it.density}" })
        put("进程ID", Process.myPid().toString())
        put("运行时长", runtimeSinceStart())
        put("内存", memorySnapshot(context))
        put("崩溃记录", if (hasCrashRecord()) "有（详见诊断报告）" else "无")
        exitReasonsSummary?.let { put("上次进程退出分类", it) }
        DownloadFailureLedger.summary()?.let { put("下载失败分类（本次运行）", "\n$it") }
        siteErrors.summary()?.let { put("匿名站点错误统计（本次运行）", "\n$it") }
    }

    private fun runtimeSinceStart(): String {
        val started = installedAtElapsedMs
        val now = android.os.SystemClock.elapsedRealtime()
        val elapsedSec = if (started > 0L && now >= started) (now - started) / 1000L else 0L
        return "${elapsedSec}s"
    }

    private fun memorySnapshot(context: Context): String = runCatching {
        val runtime = Runtime.getRuntime()
        val heapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        val lowMb = memoryInfo.availMem / (1024 * 1024)
        "heap=${heapMb}MB/${maxMb}MB 可用=${lowMb}MB 低内存=${memoryInfo.lowMemory}"
    }.getOrDefault("unknown")

    private fun snapshotDirectory(context: Context): File = File(context.cacheDir, "feedback")

    private const val TAG = "RavenDiagnostics"
    private const val EXIT_HISTORY_LIMIT = 8
    private val ABNORMAL_EXIT_REASONS = setOf(
        android.app.ApplicationExitInfo.REASON_CRASH,
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
        android.app.ApplicationExitInfo.REASON_ANR,
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY,
        android.app.ApplicationExitInfo.REASON_SIGNALED,
    )

    /** Exposed for tests/diagnostics UI: local ISO timestamp of the last entry. */
    fun lastEntryTimestamp(): String? = RavenLog.snapshot(1).lastOrNull()?.let { LogClock.iso(it.timestampMs) }
}

/** Bounded, in-memory counts. Keys contain no exception messages or request data. */
internal class AnonymousSiteErrorCounts {
    private data class Key(val siteId: SiteId, val type: SiteErrorType, val host: String?, val status: Int?) {
        fun summary(count: Long): String =
            "${siteId.value} · ${type.name} · ${host ?: "—"} · ${status?.let { "HTTP $it" } ?: "—"} · $count"
    }

    private val counts = LinkedHashMap<Key, Long>()
    private var overflowCount = 0L

    fun record(siteId: SiteId, type: SiteErrorType, mirrorHost: String?, httpStatus: Int?) {
        if (!siteId.isLive) return
        val host = mirrorHost?.lowercase(Locale.ROOT)?.let { candidate ->
            candidate.takeIf { it.length <= 253 && '.' in it }?.let {
                runCatching { URI("https", it, null, null).host }.getOrNull()?.takeIf { it == candidate }
            }
        }
        val key = Key(siteId, type, host, httpStatus?.takeIf { it in 100..599 })
        synchronized(counts) {
            val existing = counts[key]
            when {
                existing != null -> counts[key] = existing + 1L
                counts.size < MAX_GROUPS -> counts[key] = 1L
                else -> overflowCount++
            }
        }
    }

    fun summary(): String? = synchronized(counts) {
        if (counts.isEmpty()) return null
        buildString {
            appendLine("站点 · 错误类型 · 镜像域名 · HTTP 状态 · 次数")
            for ((key, count) in counts.entries.sortedByDescending { it.value }) {
                appendLine(key.summary(count))
            }
            if (overflowCount > 0) append("其余分组 · $overflowCount 次")
        }.trimEnd()
    }

    fun clear() = synchronized(counts) {
        counts.clear()
        overflowCount = 0L
    }

    private companion object {
        const val MAX_GROUPS = 128
    }
}
