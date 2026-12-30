package com.raven.app.tools.sitecanary

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.RustCoreStartupVerifier
import com.raven.app.core.common.RustParsers
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun main(args: Array<String>) {
    val selfCheck = args.singleOrNull() == "--self-check"
    require(selfCheck || (args.size in 1..2 && !args.first().startsWith("--"))) {
        "Usage: site-canary --self-check | <report.json> [local-http-proxy-port]"
    }
    RustCoreStartupVerifier.requireReady(requirePlugins = true)
    // Initialize the same platform trust store and HTTP JNI bridge before counting any site failures.
    NativeHttpBridge.defaultTrustAnchorsForNative()
    if (selfCheck) {
        println("Site canary ready (Rust contract ${RustParsers.CONTRACT_VERSION})")
        return
    }
    val output = Path.of(args.first()).toAbsolutePath()
    val report = CanaryHttpClient(canaryClient(args.getOrNull(1)?.toInt())).use { transport ->
        val registry = productionRegistry(transport)
        // Some feeds populate the plugin's detail cache. A fresh registry exercises detail over HTTP.
        val detailRegistry by lazy { productionRegistry(transport) }
        runBlocking {
            CanaryRunner(registry.allPlugins(), detailPlugin = { detailRegistry.require(it.id) }).run()
        }
    }
    Files.createDirectories(output.parent)
    val json = Json { prettyPrint = true }
    Files.writeString(output, json.encodeToString(report) + "\n")
    for (site in report.sites) {
        val stages = site.probes.joinToString(" ") { probe ->
            val codes = probe.http.joinToString(",") { "${it.host}=${it.status}" }.ifEmpty { "-" }
            "${probe.stage}=${probe.outcome}/${probe.durationMs}ms/$codes" +
                (probe.siteException?.let { "/$it" } ?: "") + (probe.reason?.let { "/$it" } ?: "")
        }
        println("${site.siteId} ${site.durationMs}ms $stages")
    }
}
