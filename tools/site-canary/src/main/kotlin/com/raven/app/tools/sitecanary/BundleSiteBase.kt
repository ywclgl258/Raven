package com.raven.app.tools.sitecanary

import java.io.File
import kotlinx.serialization.json.Json
import java.security.MessageDigest

fun main(args: Array<String>) {
    val folder = File(args[0]).apply { mkdirs() }
    val android = File(requireNotNull(System.getenv("ANDROID_HOME")), "platforms/android-37.1/android.jar")
    val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    val tool = classpath.single { it.name == "site-canary.jar" }
    val bridge = folder.resolve("bridge.jar")
    extractEntry(tool, bridge, "SiteBase")
    val modules = setOf("video.jar", "comic.jar", "gallery.jar", "audio.jar", "novel.jar")
    val (sites, host) = (classpath - tool).partition { it.name in modules || it.name.startsWith("jsoup-") }
    check(sites.size == modules.size + 1)
    fun run(name: String, options: List<String>) {
        val command = listOf(
            File(System.getProperty("java.home"), "bin/java").path,
            "-cp", args[1], "com.android.tools.r8.$name",
        )
        check(ProcessBuilder(command + options).inheritIO().start().waitFor() == 0) { "$name failed" }
    }
    val libraries = listOf("--lib", android.path)
    run(
        "D8",
        listOf("--release", "--min-api", "24", "--output", folder.path) + libraries +
            host.flatMap { listOf("--classpath", it.path) } + (sites + bridge).map(File::getPath),
    )
    val dex = folder.listFiles().orEmpty().single { it.extension == "dex" }
    check(dex.length() in 1..(8L shl 20))
    run(
        "tracereferences.TraceReferences",
        listOf("--keep-rules", "--output", folder.resolve("host.pro").path, "--lib", System.getProperty("java.home")) +
            (sites + bridge).flatMap { listOf(if (it.name.startsWith("jsoup-")) "--lib" else "--source", it.path) } +
            host.flatMap { listOf("--target", it.path) },
    )
    keepSiteCallbacks(folder.resolve("host.pro"))
    val reads = productionPlugins(offline).mapNotNull { plugin ->
        plugin.accountReads?.let { plugin.id.value to it }
    }.toMap()
    val assets = folder.resolve("assets").apply { mkdirs() }
    assets.resolve("account-reads.json").writeText(Json.encodeToString(reads))
    val digest = MessageDigest.getInstance("SHA-256").digest(dex.readBytes()).toHexString()
    folder.resolve("sha256.txt").writeText(digest + "\n")
}

internal fun keepSiteCallbacks(rules: File) {
    // TraceReferences sees calls into the host. Also preserve callbacks implemented only in the DEX.
    val callbacks = rules.readLines().asSequence()
        .filter { it.startsWith("-keep interface ") }
        .map { it.removePrefix("-keep interface ").substringBefore(' ') }
        .filter {
            it.startsWith("com.raven.app.core.sitespi.") ||
                it.startsWith("kotlin.jvm.functions.Function") || it == "kotlin.coroutines.Continuation"
        }.toSortedSet()
    check("com.raven.app.core.sitespi.SitePlugin" in callbacks)
    rules.appendText(callbacks.joinToString("\n", prefix = "\n", postfix = "\n") {
        "-keep,includedescriptorclasses interface $it { *; }"
    })
}
