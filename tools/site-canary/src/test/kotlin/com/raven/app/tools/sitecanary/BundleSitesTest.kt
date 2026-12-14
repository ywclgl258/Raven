package com.raven.app.tools.sitecanary

import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
        val unrelated = temp.newFile("unrelated.jar")
        val commands = mutableListOf<List<String>>()
        bundleSites(args, listOf(jar, common, unrelated), android) { command ->
            commands.add(command)
            val scratch = File(command[command.indexOf("--output") + 1])
            if ("--pg-conf" in command) assertTrue(scratch.resolve("keep.pro").readText().contains("SitePlugin"))
            scratch.resolve("classes.dex").writeText("fixture")
            0
        }
        assertEquals(2, commands.size)
        assertTrue("com.android.tools.r8.D8" in commands.first())
        assertTrue(common.path in commands.first())
        assertFalse(unrelated.path in commands.first())
        assertTrue("com.android.tools.r8.R8" in commands.last())
        assertTrue("--pg-conf" in commands.last())
        JarFile(output.resolve("worker.jar")).use { worker ->
            assertEquals(classes, worker.entries().asSequence().map { it.name }.toList())
            assertTrue(worker.entries().asSequence().all { it.time == 0L })
        }
        val draft = Json.parseToJsonElement(output.resolve("draft.json").readText()).jsonObject
        val site = draft.getValue("entries").jsonArray.single().jsonObject
        assertEquals("mangacopy", site.getValue("id").jsonPrimitive.content)
        assertEquals("active", site.getValue("status").jsonPrimitive.content)
        assertTrue(output.resolve("mangacopy.dex").isFile)
        assertTrue(output.resolve("worker.dex").isFile)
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
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, listOf(jar), missing, never) }
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, emptyList(), android, never) }
        assertThrows(IllegalArgumentException::class.java) { bundleSites(args, listOf(jar), android, never) }
        assertFalse(output.resolve("worker.jar").exists())
    }

    @Test
    fun failedCompilationCleansScratchDirectoryAndSkipsDraft() {
        val jar = source("$prefix.class")
        assertThrows(IllegalStateException::class.java) { bundleSites(args, listOf(jar), android) { 1 } }
        assertFalse(output.resolve("draft.json").exists())
        assertFalse(output.listFiles().orEmpty().any { it.isDirectory })
    }
}
