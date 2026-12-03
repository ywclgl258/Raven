package com.raven.app

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.core.content.edit
import com.raven.app.core.common.log.Diagnostics
import com.raven.app.core.common.log.LogClock
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.network.SiteErrorType
import com.raven.app.feature.settings.FeedbackDiagnosticSource
import com.raven.app.feature.settings.RavenAppInfo
import java.io.File
import java.net.URI
import java.util.Locale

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

    fun install(context: Context, info: RavenAppInfo, debuggable: Boolean) {
        if (diagnostics != null) return
        installedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, "diagnostics")
        val preferences = appContext.getSharedPreferences("raven_diagnostics", Context.MODE_PRIVATE)
        if (!preferences.getBoolean("redacted_logs", false)) {
            File(dir, "raven.log").delete()
            File(dir, "raven.log.1").delete()
            File(dir, "crash.log").delete()
            preferences.edit {
                remove("install_id")
                putBoolean("redacted_logs", true)
            }
        }
        snapshotDirectory(appContext).deleteRecursively()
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

    fun isInstalled(): Boolean = diagnostics != null

    override fun record(siteId: SiteId, type: SiteErrorType, mirrorHost: String?, httpStatus: Int?) {
        siteErrors.record(siteId, type, mirrorHost, httpStatus)
    }

    override fun snapshot(): File? = synchronized(snapshotLock) {
        val engine = diagnostics ?: return@synchronized null
        val context = appContext ?: return@synchronized null
        var target: File? = null
        try {
            val file = File.createTempFile("raven-diagnostics-", ".txt", snapshotDirectory(context).apply { mkdirs() })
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

    /** Clears app-managed diagnostic data, including any unused upload snapshots. */
    fun clear() = synchronized(snapshotLock) {
        diagnostics?.clear()
        siteErrors.clear()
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
