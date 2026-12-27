package com.raven.app.tools.sitecanary

import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.directorySections
import com.raven.app.core.sitespi.feedSections
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

internal val offline = object : HttpClientAdapter {
    override suspend fun execute(request: SiteHttpRequest) = error("No network while packaging")
}

fun main(args: Array<String>) {
    val module = File(checkNotNull(System.getProperty("raven.workerModule")) { "Use :tools:site-canary:bundleSites" })
    val sdk = File(requireNotNull(System.getenv("ANDROID_HOME")))
    val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    bundleSites(args, classpath, sdk.resolve("platforms/android-37.1/android.jar"), module) { command ->
        ProcessBuilder(command).inheritIO().start().waitFor()
    }
}

internal fun bundleSites(
    args: Array<String>,
    classpath: List<File>,
    android: File,
    module: File,
    runCompiler: (List<String>) -> Int,
) {
    require(args.size in 4..5) { "Expected output directory, site ID, compiler, extra plugins and optional signed-origin IDs" }
    val signed = args.getOrNull(4).orEmpty().split(',').filter(String::isNotBlank).toSet()
    val compiler = File(args[2])
    require(compiler.isFile && android.isFile) { "Missing Android SDK compiler or platform" }
    val source = requireNotNull(classpath.singleOrNull { it.name == "site-canary.jar" && it.isFile }) {
        "Expected one site-canary.jar on the classpath"
    }
    val output = File(args.first())
    val additions = args[3].split(',').filter(String::isNotBlank).map { name ->
        require(name.matches(Regex("""com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin""")))
        openSite(name, offline).also { plugin ->
            val identity = if (plugin.id.value in signed) CatalogSite.withSignedOrigins(plugin.descriptor)
            else CatalogSite(plugin.descriptor)
            identity.verifyImplementation(plugin)
        }
    }
    val all = productionPlugins(offline) + additions
    require(all.distinctBy { it.id }.size == all.size) { "Duplicate site ID" }
    val requested = args[1].split(',').filter(String::isNotBlank).toSet()
    val sites = all.filter { requested.isEmpty() || it.id.value in requested }
    require(sites.isNotEmpty() && sites.map { it.id.value }.containsAll(requested + signed)) { "Unknown site" }
    val runtime = classpath.filter { jar ->
        jar.name in setOf("common.jar", "model.jar", "site-spi.jar") ||
            listOf("kotlin-stdlib-", "kotlinx-coroutines-core-jvm-", "kotlinx-serialization-", "jsoup-")
                .any(jar.name::startsWith)
    }
    require(output.isDirectory || output.mkdirs()) { "Cannot create output directory" }
    val worker = output.resolve("worker.jar")
    extractEntry(source, worker, "SiteWorker")
    val dex = DexCompiler(compiler, android, output, runCompiler)
    val channels = all.associate { plugin ->
        plugin.id.value to (plugin.feedSections() + plugin.directorySections())
            .filterNot { it.requiresAuth || it.accountList != null }
    }
    val moduleClass = buildSiteModuleClass(module, output, Json.encodeToString(channels))
    val annotations = classpath.filter { it.name.startsWith("annotations-") || it.name.startsWith("jspecify-") }
    dex.compile("worker", runtime + worker + moduleClass, libs = annotations)
    check(output.resolve("worker.dex").length() <= SiteWire.MAX_WORKER) { "Worker exceeds the wire limit" }
    val entries = sites.map { plugin ->
        val entry = plugin.javaClass
        val jar = File(entry.protectionDomain.codeSource.location.toURI())
        val id = plugin.id.value
        check(openSite(entry.name, offline).descriptor == plugin.descriptor)
        if (id in signed) CatalogSite.withSignedOrigins(plugin.descriptor).verifyImplementation(plugin)
        dex.compile(id, listOf(jar), entry.name, classpath - jar)
        buildJsonObject {
            put("id", id)
            put("status", "active")
            put("version", 1)
            put("minHostVersion", 61)
            put("entry", entry.name)
            if (!plugin.id.isKnown || id in signed) put("descriptor", Json.encodeToJsonElement(plugin.descriptor))
        }
    }
    val draft = buildJsonObject {
        put("schemaVersion", if (signed.isEmpty()) 2 else 3)
        put("revision", 1)
        put("entries", kotlinx.serialization.json.JsonArray(entries))
    }
    output.resolve("draft.json").writeText(Json.encodeToString(draft) + "\n")
}

private class DexCompiler(
    private val compiler: File,
    private val android: File,
    private val output: File,
    private val runCompiler: (List<String>) -> Int,
) {
    fun compile(id: String, sources: List<File>, entry: String? = null, libs: List<File> = emptyList()) {
        val scratch = Files.createTempDirectory(output.toPath(), "dex-").toFile()
        try {
            val command = mutableListOf(
                File(System.getProperty("java.home"), "bin/java").path, "-XX:ActiveProcessorCount=4",
                "-cp", compiler.path, "com.android.tools.r8.R8", "--release", "--min-api", "29", "--no-data-resources",
                "--lib", android.path, "--output", scratch.path,
            )
            val rules = scratch.resolve("keep.pro")
            // Site DEX files link against the worker at runtime. Preserve its full API even
            // when a particular build only packages one site.
            val keep = if (entry == null) {
                "-dontshrink\n-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,Exceptions"
            } else {
                "-keep class $entry { *; }\n-keepclassmembers class ** { *; }"
            }
            rules.writeText("-dontobfuscate\n-dontoptimize\n$keep\n-dontwarn org.jspecify.annotations.**\n")
            command.addAll(listOf("--pg-conf", rules.path))
            libs.forEach { command.addAll(listOf("--lib", it.path)) }
            command.addAll(sources.map(File::getPath))
            check(runCompiler(command) == 0) { "DEX compilation failed for $id" }
            val result = scratch.listFiles().orEmpty().single { it.extension == "dex" }
            result.copyTo(output.resolve("$id.dex"), overwrite = true)
        } finally {
            scratch.deleteRecursively()
        }
    }
}

internal fun extractEntry(source: File, worker: File, name: String) {
    JarFile(source).use { jar ->
        val prefix = "com/raven/app/tools/sitecanary/$name"
        val classes = setOf(prefix, "${prefix}Kt")
        val entries = jar.entries().asSequence().filter {
            it.name.endsWith(".class") && it.name.removeSuffix(".class").substringBefore('$') in classes
        }.toList()
        require(entries.any { it.name == "$prefix.class" }) { "Missing $name.class" }
        JarOutputStream(worker.outputStream()).use { out ->
            entries.forEach { entry ->
                out.putNextEntry(JarEntry(entry.name).apply { time = 0 })
                jar.getInputStream(entry).use { it.copyTo(out) }
                out.closeEntry()
            }
        }
    }
}
