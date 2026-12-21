package com.raven.app.tools.sitecanary

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking

/** Explicit opt-in only. No URLs, response bodies, session values or user content in the report. */
object NativePublicAudit {
    private fun snapshot() = checkNotNull(RustParsers.operationCounts()) { "Build the host library with device-metrics" }

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 2)
        check(RustParsers.load())
        val requested = args[0].split('+').toSet()
        val output = Path.of(args[1])
        Files.createDirectories(output.parent)
        Files.newBufferedWriter(output).use { report ->
            val port = System.getProperty("raven.nativeAuditProxyPort")?.toInt()
            CanaryHttpClient(canaryClient(port)).use { transport ->
                val registry = productionRegistry(transport)
                val selected = SiteId.ALL_LIVE.filter { args[0] == "all" || it.value in requested }
                require(selected.isNotEmpty() && (args[0] == "all" || selected.size == requested.size))
                val detail by lazy { productionRegistry(transport) }
                for (id in selected) {
                    val before = snapshot()
                    val rejected = RustParsers.rejectedFrames()
                    val site = runBlocking {
                        CanaryRunner(listOf(registry.require(id)), detailPlugin = { detail.require(it.id) })
                            .run(includeSearch = false, includeSeries = true).sites.single()
                    }
                    val outcomes = site.probes.filter { it.stage != "search" }.joinToString(" ") {
                        val status = it.http.lastOrNull()?.status ?: 0
                        "${it.stage}=${it.outcome}/$status/${it.siteException ?: it.reason ?: "-"}"
                    }
                    val after = RustParsers.rejectedFrames()
                    val counts = snapshot().mapNotNull { (op, value) ->
                        if (op == 900) return@mapNotNull null
                        val success = value.first - (before[op]?.first ?: 0)
                        val missing = value.second - (before[op]?.second ?: 0)
                        val declined = (after[op] ?: 0) - (rejected[op] ?: 0)
                        if (success + missing + declined == 0) null else "$op=$success/$missing/$declined"
                    }
                    report.appendLine("${id.value} $outcomes ${counts.joinToString(" ")}")
                    report.flush()
                }
            }
        }
    }
}
