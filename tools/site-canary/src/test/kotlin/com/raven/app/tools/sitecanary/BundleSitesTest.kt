package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BundleSitesTest {
    @get:Rule val temp = TemporaryFolder()

    private val prefix = "com/raven/app/tools/sitecanary/SiteWorker"
    private val output get() = temp.root.resolve("bundle")
    private val android by lazy { temp.newFile("android.jar") }
    private val compiler by lazy { temp.newFile("compiler.jar") }
    private val wasmHeader = byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0)
    private val module by lazy {
        // A valid custom section with an empty name and 64 KiB of incompressible data spans multiple DEX strings.
        val section = byteArrayOf(0, 0x81.toByte(), 0x80.toByte(), 4, 0) + kotlin.random.Random(42).nextBytes(65536)
        temp.newFile("parser.wasm").apply { writeBytes(wasmHeader + section) }
    }
    private val args get() = arrayOf(output.path, "mangacopy", compiler.path, "")

    private fun source(vararg names: String): File = temp.newFile("site-canary.jar").also { source ->
        JarOutputStream(source.outputStream()).use { jar ->
            names.forEach { name ->
                jar.putNextEntry(JarEntry(name))
                jar.write(name.toByteArray())
                jar.closeEntry()
            }
        }
    }

    @Test
    fun bundlesOnlyWorkerClassesAndRequestedPlugin() {
        val classes = listOf("$prefix.class", "$prefix\$Companion.class", "${prefix}Kt.class")
        val jar = source(*classes.toTypedArray(), "${prefix}Test.class", "$prefix.txt", "Other.class")
        val common = temp.newFile("common.jar")
        val annotations = temp.newFile("annotations-1.jar")
        val unrelated = temp.newFile("unrelated.jar")
        val commands = mutableListOf<List<String>>()
        bundleSites(args, listOf(jar, common, annotations, unrelated), android, module) { command ->
            commands.add(command)
            val scratch = File(command[command.indexOf("--output") + 1])
            val rules = scratch.resolve("keep.pro").readText()
            assertTrue("com.android.tools.r8.R8" in command)
            assertTrue("--no-data-resources" in command)
            assertTrue("-dontobfuscate" in rules && "-dontoptimize" in rules)
            if (commands.size == 1) {
                assertTrue("-dontshrink" in rules && "*Annotation*" in rules)
            } else {
                assertTrue("SitePlugin" in rules && "-dontshrink" !in rules)
            }
            scratch.resolve("classes.dex").writeText("fixture")
            0
        }
        assertEquals(2, commands.size)
        val workerCommand = commands.first()
        assertTrue(common.path in workerCommand)
        assertTrue(listOf("--lib", annotations.path) in workerCommand.windowed(2))
        assertFalse(unrelated.path in commands.first())
        val moduleClass = output.resolve("SiteModule.class")
        assertTrue(moduleClass.path in commands.first())
        val generated = object : ClassLoader(null) {
            fun loadModule(bytes: ByteArray) = defineClass("com.raven.app.tools.sitecanary.SiteModule", bytes, 0, bytes.size)
        }.loadModule(moduleClass.readBytes())
        assertArrayEquals(module.readBytes(), generated.getMethod("bytes").invoke(null) as ByteArray)
        val json = generated.getMethod("channels").invoke(null) as String
        val menus = Json.decodeFromString<Map<String, List<SiteSectionSpec>>>(json)
        assertEquals(SiteId.ALL_LIVE.map { it.value }.toSet(), menus.keys)
        assertTrue(menus.getValue("missav").any { it.id == "new" })
        assertFalse(menus.values.flatten().any { it.requiresAuth || it.accountList != null })
        assertTrue("--pg-conf" in commands.last())
        JarFile(output.resolve("worker.jar")).use { worker ->
            assertEquals(classes, worker.entries().asSequence().map { it.name }.toList())
            assertTrue(worker.entries().asSequence().all { it.time == 0L })
        }
        val draft = Json.parseToJsonElement(output.resolve("draft.json").readText()).jsonObject
        val site = draft.getValue("entries").jsonArray.single().jsonObject
        assertEquals("61", site.getValue("minHostVersion").jsonPrimitive.content)
        assertEquals("mangacopy", site.getValue("id").jsonPrimitive.content)
        assertEquals("active", site.getValue("status").jsonPrimitive.content)
        assertTrue(output.resolve("mangacopy.dex").isFile)
        assertTrue(output.resolve("worker.dex").isFile)
    }

    @Test
    fun malformedOrOversizedModulesNeverReachDexCompilation() {
        val jar = source("$prefix.class")
        val never: (List<String>) -> Int = { error("Unexpected DEX compilation") }
        for (bytes in listOf(wasmHeader.copyOf(7), ByteArray(8), wasmHeader + ByteArray(6 shl 20))) {
            module.writeBytes(bytes)
            assertThrows(IllegalArgumentException::class.java) {
                bundleSites(args, listOf(jar), android, module, never)
            }
        }
        assertFalse(output.resolve("SiteModule.class").exists())
        assertFalse(output.resolve("draft.json").exists())
    }

    @Test
    fun callbacksAreLimitedToTracedPluginAndKotlinInterfaces() {
        val rules = temp.newFile("host.pro")
        rules.writeText("-keep interface other.Type {\n}\n")
        assertThrows(IllegalStateException::class.java) { keepSiteCallbacks(rules) }
        val api = "com.raven.app.core.sitespi.SitePlugin"
        val callback = "kotlin.jvm.functions.Function1"
        rules.appendText("-keep interface $api {\n}\n-keep interface $callback {\n}\n")
        keepSiteCallbacks(rules)
        val generated = rules.readLines().filter { it.startsWith("-keep,") }
        assertEquals(listOf(api, callback).map { "-keep,includedescriptorclasses interface $it { *; }" }, generated)
    }

    @Test
    fun missingInputsAreRejectedBeforeCompilation() {
        val missing = temp.root.resolve("missing")
        val jar = source("Other.class")
        val never: (List<String>) -> Int = { error("No compilation expected") }
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, listOf(jar), missing, module, never) }
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, emptyList(), android, module, never) }
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, listOf(jar), android, module, never) }
        assertFalse(output.resolve("worker.jar").exists())
    }

    @Test
    fun failedCompilationCleansScratchDirectoryAndSkipsDraft() {
        val jar = source("$prefix.class")
        assertThrows(IllegalStateException::class.java) { bundleSites(args, listOf(jar), android, module) { 1 } }
        assertFalse(output.resolve("draft.json").exists())
        assertFalse(output.listFiles().orEmpty().any { it.isDirectory })
    }
}
