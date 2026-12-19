package com.raven.app.shared.designsystem

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Project-wide HarmonyOS v5.0 static enforcement test across all v2 handwritten Kotlin sources
 * under `shared/` and `apps/`. Guarantees the design system is respected from the base framework up.
 */
class RavenDesignSystemV5RulesTest {
    private val repoRoot: File = resolveRepoRoot()

    private fun resolveRepoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "shared").isDirectory) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root from ${File("").absolutePath}")
    }

    private fun collectV2MainKotlinFiles(): List<File> = listOf("shared", "apps")
        .map { File(repoRoot, it) }
        .filter { it.isDirectory }
        .flatMap { root ->
            root.walkTopDown()
                .onEnter { dir -> dir.name != "build" && !dir.name.endsWith("Test") }
                .filter { file ->
                    file.isFile &&
                        file.extension == "kt" &&
                        file.path.replace('\\', '/').let { p ->
                            p.contains("/src/main/") ||
                                p.contains("/src/commonMain/") ||
                                p.contains("/src/androidMain/") ||
                                p.contains("/src/desktopMain/") ||
                                p.contains("/src/jvmSharedMain/")
                        }
                }
                .toList()
        }

    private fun stripComments(source: String): String {
        val commentRegex = Regex("""//[^\r\n]*|/\*[\s\S]*?\*/""")
        return commentRegex.replace(source) { match ->
            match.value.replace(Regex("[^\\r\\n]"), " ")
        }
    }

    private fun effectiveLineCount(source: String): Int = source
        .lineSequence()
        .map { it.trim() }
        .count { it.isNotEmpty() && !it.startsWith("package ") && !it.startsWith("import ") }

    private fun rel(file: File): String = file.relativeTo(repoRoot).path.replace('\\', '/')

    private fun assertClean(rule: String, violations: List<String>) {
        assertTrue(violations.isEmpty(), "$rule:\n${violations.joinToString("\n")}")
    }

    @Test
    fun no_legacy_design_hex_in_v2_sources() {
        val forbidden = Regex("""(?i)(?:0x(?:FF)?(?:FF8DB4|09090B|FF4D58)\b|#(?:FF)?(?:FF8DB4|09090B|FF4D58)\b)""")
        val hits = collectV2MainKotlinFiles()
            .filter { forbidden.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("Legacy hex (#FF8DB4 / #09090B / #FF4D58) forbidden in v2", hits)
    }

    @Test
    fun no_hardcoded_hex_color_outside_shared_designsystem_theme() {
        val pattern = Regex("""\bColor\s*\(\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]+\b""")
        val hits = collectV2MainKotlinFiles()
            .filter { !rel(it).startsWith("shared/designsystem/src/commonMain/kotlin/com/raven/app/shared/designsystem/theme/") }
            .filter { pattern.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("Hardcoded Color(0x...) forbidden outside shared/designsystem/.../theme/", hits)
    }

    @Test
    fun no_material_icons_imports_in_v2_sources() {
        val pattern = Regex("""\bandroidx\.compose\.material\.icons\b""")
        val hits = collectV2MainKotlinFiles()
            .filter { pattern.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("Material Icons forbidden; use RavenIcons", hits)
    }

    @Test
    fun bare_m3_interactive_controls_confined_to_shared_designsystem_components() {
        val pattern = Regex(
            """\b(?:Button|OutlinedButton|TextButton|IconButton|OutlinedTextField|TextField|AlertDialog|ModalBottomSheet)\s*\(""",
        )
        val hits = collectV2MainKotlinFiles()
            .filter { !rel(it).startsWith("shared/designsystem/src/commonMain/kotlin/com/raven/app/shared/designsystem/component/") }
            .filter { pattern.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("Bare Material 3 controls must stay inside shared/designsystem/.../component/", hits)
    }

    @Test
    fun designsystem_components_remain_stateless_and_uniffi_stays_in_core_bridge() {
        val stateFlow = Regex("""\bkotlinx\.coroutines\.flow\.StateFlow\b""")
        val uniffi = Regex("""(?m)^\s*import\s+uniffi\.""")
        val files = collectV2MainKotlinFiles()

        val stateHits = files
            .filter { rel(it).contains("/shared/designsystem/") && rel(it).contains("/component/") }
            .filter { stateFlow.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("StateFlow forbidden in shared/designsystem components", stateHits)

        val uniffiHits = files
            .filter { !rel(it).startsWith("shared/core-bridge/") }
            .filter { uniffi.containsMatchIn(stripComments(it.readText())) }
            .map(::rel)
        assertClean("uniffi.* imports must stay strictly inside shared/core-bridge/", uniffiHits)
    }

    @Test
    fun canonical_wrappers_enforce_control_stroke_focus_ring_shapes_and_touch_target() {
        val componentDir = File(
            repoRoot,
            "shared/designsystem/src/commonMain/kotlin/com/raven/app/shared/designsystem/component",
        )
        val buttons = stripComments(File(componentDir, "RavenButtons.kt").readText())
        val textField = stripComments(File(componentDir, "RavenTextField.kt").readText())
        for ((name, code) in listOf("RavenButtons.kt" to buttons, "RavenTextField.kt" to textField)) {
            assertTrue(code.contains("controlStroke"), "$name must use controlStroke")
            assertTrue(code.contains("ravenFocusRing"), "$name must apply ravenFocusRing")
            assertTrue(code.contains("RavenShapes"), "$name must use RavenShapes")
        }
        assertTrue(buttons.contains("ravenTouchTarget"), "RavenButtons.kt must enforce ravenTouchTarget")
    }

    @Test
    fun v2_files_and_composables_stay_within_line_budgets() {
        val fileViolations = collectV2MainKotlinFiles().mapNotNull { file ->
            val path = rel(file)
            val limit = if (path.startsWith("shared/designsystem/")) 350 else 450
            val count = effectiveLineCount(file.readText())
            if (count > limit) "$path ($count > $limit effective lines)" else null
        }
        assertClean("v2 file line budget exceeded", fileViolations)
    }
}
