package com.raven.app.tools.sitecanary

import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

private val offline = object : HttpClientAdapter {
    override suspend fun execute(request: SiteHttpRequest) = error("No network while packaging")
}

fun main(args: Array<String>) {
    val output = File(args.first()).apply { mkdirs() }
    val additions = args[3].split(',').filter(String::isNotBlank).map { name ->
        require(name.matches(Regex("""com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin""")))
        openSite(name, offline).also { CatalogSite(it.descriptor).verifyImplementation(it) }
    }
    val all = productionRegistry(offline).allPlugins() + additions
    require(all.distinctBy { it.id }.size == all.size) { "Duplicate site ID" }
    val sites = all.filter { args[1].isBlank() || args[1] == it.id.value }
    require(sites.isNotEmpty()) { "Unknown site" }
    val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    val sdk = File(requireNotNull(System.getenv("ANDROID_HOME")))
    val compiler = File(args[2])
    val android = sdk.resolve("platforms/android-37.1/android.jar")
    require(compiler.isFile && android.isFile) { "Missing Android SDK compiler or platform" }
    val runtime = classpath.filter { jar ->
        jar.name in setOf("common.jar", "model.jar", "site-spi.jar") ||
            listOf("kotlin-stdlib-", "kotlinx-coroutines-core-jvm-", "kotlinx-serialization-", "jsoup-")
                .any(jar.name::startsWith)
    }
    val worker = output.resolve("worker.jar")
    JarFile(classpath.single { it.name == "site-canary.jar" }).use { jar ->
        JarOutputStream(worker.outputStream()).use { out ->
            val entries = jar.entries().asSequence().filter { it.name.startsWith("com/raven/app/tools/sitecanary/SiteWorker") }
            entries.forEach { entry ->
                out.putNextEntry(JarEntry(entry.name).apply { time = 0 })
                jar.getInputStream(entry).use { it.copyTo(out) }
                out.closeEntry()
            }
        }
    }
    val dex = DexCompiler(compiler, android, output)
    dex.compile("worker", runtime + worker)
    val entries = sites.map { plugin ->
        val entry = plugin.javaClass
        val jar = File(entry.protectionDomain.codeSource.location.toURI())
        val id = plugin.id.value
        check(openSite(entry.name, offline).descriptor == plugin.descriptor)
        dex.compile(id, listOf(jar), entry.name, classpath - jar)
        buildJsonObject {
            put("id", id)
            put("status", "active")
            put("version", 1)
            put("entry", entry.name)
            if (!plugin.id.isKnown) put("descriptor", Json.encodeToJsonElement(plugin.descriptor))
        }
    }
    val draft = buildJsonObject {
        put("schemaVersion", 2)
        put("revision", 1)
        put("entries", kotlinx.serialization.json.JsonArray(entries))
    }
    output.resolve("draft.json").writeText(Json.encodeToString(draft) + "\n")
}

private class DexCompiler(val compiler: File, val android: File, val output: File) {
    fun compile(id: String, sources: List<File>, entry: String? = null, libs: List<File> = emptyList()) {
        val scratch = Files.createTempDirectory(output.toPath(), "dex-").toFile()
        try {
            val tool = if (entry == null) "D8" else "R8"
            val command = mutableListOf(
                File(System.getProperty("java.home"), "bin/java").path, "-XX:ActiveProcessorCount=4",
                "-cp", compiler.path, "com.android.tools.r8.$tool", "--release", "--min-api", "29",
                "--lib", android.path, "--output", scratch.path,
            )
            if (entry != null) {
                val rules = scratch.resolve("keep.pro")
                rules.writeText(
                    """
                    -dontobfuscate
                    -dontoptimize
                    -keep class $entry { *; }
                    -keepclassmembers class ** { *; }
                    -dontwarn org.jspecify.annotations.**
                    """.trimIndent(),
                )
                command.addAll(listOf("--pg-conf", rules.path))
                libs.forEach { command.addAll(listOf("--lib", it.path)) }
            }
            command.addAll(sources.map(File::getPath))
            check(ProcessBuilder(command).inheritIO().start().waitFor() == 0) { "DEX compilation failed for $id" }
            val result = scratch.listFiles().orEmpty().single { it.extension == "dex" }
            result.copyTo(output.resolve("$id.dex"), overwrite = true)
        } finally {
            scratch.deleteRecursively()
        }
    }
}
