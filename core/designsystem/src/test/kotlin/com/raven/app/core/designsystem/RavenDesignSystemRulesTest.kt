package com.raven.app.core.designsystem

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-JVM architectural rules test enforcing Raven Design System v3.1 static contracts across
 * `:core:designsystem` and `:feature:*` handwritten main sources.
 */
class RavenDesignSystemRulesTest {
    private val repoRoot: File = resolveRepoRoot()

    @Test
    fun noLegacyR34vPinkInMainSources() {
        val pattern = Regex("0xFFFF8DB4|#FF8DB4", RegexOption.IGNORE_CASE)
        val violations = designSystemAndFeatureSources().filter { pattern.containsMatchIn(it.readText()) }
        assertNoViolations("Legacy R34V pink (#FF8DB4) found", violations)
    }

    @Test
    fun noHardcodedHexColorInDesignSystemComponents() {
        val pattern = Regex("""\bColor\s*\(\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]+\b""")
        val violations = componentSources().filter { pattern.containsMatchIn(stripKotlinComments(it.readText())) }
        assertNoViolations("Hardcoded Color(0x...) found in core/designsystem/component", violations)
    }

    @Test
    fun designSystemComponentsAreStateless() {
        val pattern = Regex("""\bkotlinx\.coroutines\.flow\.StateFlow\b""")
        val violations = componentSources().filter { pattern.containsMatchIn(stripKotlinComments(it.readText())) }
        assertNoViolations("StateFlow import forbidden in core/designsystem/component", violations)
    }

    @Test
    fun dialogHostOnlyAllowedInRavenDialog() {
        val importPattern = Regex("""\bimport\s+androidx\.compose\.ui\.window\.Dialog\b""")
        val callPattern = Regex("""(?<![A-Za-z0-9_.])(?:androidx\.compose\.ui\.window\.)?Dialog\s*\(""")
        val violations = componentSources().filter { file ->
            if (file.name == "RavenDialog.kt") return@filter false
            val code = stripKotlinComments(file.readText())
            importPattern.containsMatchIn(code) || callPattern.containsMatchIn(code)
        }
        assertNoViolations("Direct Compose Dialog host only allowed in RavenDialog.kt", violations)
    }

    @Test
    fun noMaterialIconsImportsInDesignSystemOrFeatures() {
        val pattern = Regex("""\bandroidx\.compose\.material\.icons\b""")
        val violations = designSystemAndFeatureSources().filter {
            pattern.containsMatchIn(stripKotlinComments(it.readText()))
        }
        assertNoViolations("Material Icons import forbidden; use RavenIcons", violations)
    }

    @Test
    fun noRememberInfiniteTransitionCalls() {
        val pattern = Regex("""\brememberInfiniteTransition\s*\(""")
        val violations = designSystemAndFeatureSources().filter {
            pattern.containsMatchIn(stripKotlinComments(it.readText()))
        }
        assertNoViolations("rememberInfiniteTransition forbidden; use runAmbientFrameLoop", violations)
    }

    @Test
    fun renderEffectBlurGatedToAuthorizedFiles() {
        val allowed = setOf("RavenImage.kt", "RavenSafeCover.kt", "RavenWindowBlur.kt", "RavenOpticalSurface.kt")
        val pattern = Regex("""\bRenderEffect\s*\.\s*createBlurEffect\b""")
        val violations = designSystemAndFeatureSources().filter { file ->
            file.name !in allowed && pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations("RenderEffect.createBlurEffect outside authorized blur gate files", violations)
    }

    @Test
    fun noCrimsonFullContainerSurfaceBackgrounds() {
        val pattern = Regex("""\bSurface\s*\([^)]*\bcolor\s*=\s*[^,)]*(?:colors\.crimson\b|RavenColors\.Crimson\b)""")
        val violations = componentSources().filter {
            pattern.containsMatchIn(stripKotlinComments(it.readText()))
        }
        assertNoViolations("Surface(color = crimson) forbidden in core/designsystem/component", violations)
    }

    @Test
    fun featureModulesAreIsolatedFromEachOther() {
        val pattern = Regex("""project\s*\(\s*":feature:""")
        val featureDir = File(repoRoot, "feature")
        val buildFiles = featureDir.listFiles { file -> file.isDirectory }
            .orEmpty()
            .map { File(it, "build.gradle.kts") }
            .filter(File::isFile)
        assertTrue("Expected feature/*/build.gradle.kts files", buildFiles.isNotEmpty())
        val violations = buildFiles.filter { pattern.containsMatchIn(stripKotlinComments(it.readText())) }
        assertNoViolations("Cross-feature dependency forbidden in feature/*/build.gradle.kts", violations)
    }

    @Test
    fun controlStrokeContractEnforcedAcrossInteractiveControls() {
        val componentDir = File(repoRoot, COMPONENT_DIR)
        val directControlStrokeFiles = listOf(
            "RavenSwitch.kt",
            "RavenSelectionControls.kt",
            "RavenRadioButton.kt",
            "RavenTextField.kt",
            "RavenButtonTokens.kt",
        )
        val missing = mutableListOf<String>()
        for (name in directControlStrokeFiles) {
            val file = File(componentDir, name)
            if (!file.isFile || !stripKotlinComments(file.readText()).contains("controlStroke")) {
                missing.add(name)
            }
        }
        val styledField = File(componentDir, "RavenStyledTextField.kt")
        val styledCode = if (styledField.isFile) stripKotlinComments(styledField.readText()) else ""
        if (!styledCode.contains("controlStroke") && !styledCode.contains("RavenTextField(")) {
            missing.add("RavenStyledTextField.kt (must use controlStroke or delegate to RavenTextField)")
        }
        assertTrue("Missing controlStroke contract in: $missing", missing.isEmpty())
    }

    @Test
    fun decorativeAmbientEffectsStayWithinAllowlist() {
        val allowedFiles = setOf(
            "SingleSiteDirectoryResults.kt",
            "ProfileHeroCard.kt",
            "AudioWorkCompactBody.kt",
            "AudioWorkWideBody.kt",
            "GalleryDetailHero.kt",
        )
        val pattern = Regex("""\b(?:RavenAmbientBackdrop|ravenSpringTilt|RavenShimmerText|ambientHeroGlow)\b""")
        val featureRoots = File(repoRoot, "feature").listFiles { it.isDirectory }
            .orEmpty()
            .map { File(it, "src/main/kotlin") }
            .filter(File::isDirectory)
        val violations = featureRoots.flatMap(::collectKotlinFiles).filter { file ->
            file.name !in allowedFiles && pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations(
            "Decorative ambient/shimmer/tilt effects must stay within v3.2 allowlisted files",
            violations,
        )
    }

    @Test
    fun noInstructionalTagGuideSubtitlesInFeatures() {
        val pattern = Regex("""轻点(?:搜索|浏览)\s*·\s*长按""")
        val featureRoots = File(repoRoot, "feature").listFiles { it.isDirectory }
            .orEmpty()
            .map { File(it, "src/main/kotlin") }
            .filter(File::isDirectory)
        val violations = featureRoots.flatMap(::collectKotlinFiles).filter { file ->
            pattern.containsMatchIn(file.readText())
        }
        assertNoViolations(
            "Permanent instructional tag subtitles ('轻点… · 长按…') are forbidden by v3.2",
            violations,
        )
    }

    private fun componentSources(): List<File> {
        val dir = File(repoRoot, COMPONENT_DIR)
        val files = collectKotlinFiles(dir)
        assertTrue("Expected component sources under $COMPONENT_DIR", files.isNotEmpty())
        return files
    }

    private fun designSystemAndFeatureSources(): List<File> {
        val roots = buildList {
            add(File(repoRoot, "core/designsystem/src/main/kotlin"))
            File(repoRoot, "feature").listFiles { file -> file.isDirectory }
                .orEmpty()
                .map { File(it, "src/main/kotlin") }
                .filter(File::isDirectory)
                .forEach(::add)
        }
        val files = roots.flatMap(::collectKotlinFiles)
        assertTrue("Expected designsystem and feature main sources", files.isNotEmpty())
        return files
    }

    private fun collectKotlinFiles(root: File): List<File> =
        if (!root.isDirectory) {
            emptyList()
        } else {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .toList()
        }

    private fun assertNoViolations(message: String, violations: List<File>) {
        if (violations.isEmpty()) return
        val formatted = violations.joinToString("\n") { it.relativeTo(repoRoot).path.replace('\\', '/') }
        assertTrue("$message:\n$formatted", false)
    }

    private companion object {
        const val COMPONENT_DIR = "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component"

        fun resolveRepoRoot(): File {
            var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
            while (current != null) {
                if (File(current, "settings.gradle.kts").isFile && File(current, "core/designsystem").isDirectory) {
                    return current
                }
                current = current.parentFile
            }
            error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
        }

        fun stripKotlinComments(source: String): String {
            val out = StringBuilder(source.length)
            var index = 0
            var blockDepth = 0
            var inLineComment = false
            var inString = false
            var inRawString = false
            while (index < source.length) {
                val c = source[index]
                val next = source.getOrNull(index + 1)
                when {
                    inLineComment -> {
                        if (c == '\n') { inLineComment = false; out.append(c) }
                        index++
                    }
                    blockDepth > 0 -> {
                        when {
                            c == '/' && next == '*' -> { blockDepth++; index += 2 }
                            c == '*' && next == '/' -> { blockDepth--; index += 2 }
                            else -> { if (c == '\n') out.append(c); index++ }
                        }
                    }
                    inRawString -> {
                        out.append(c)
                        if (c == '"' && next == '"' && source.getOrNull(index + 2) == '"') {
                            out.append("\"\""); inRawString = false; index += 3
                        } else {
                            index++
                        }
                    }
                    inString -> {
                        out.append(c)
                        if (c == '\\' && next != null) {
                            out.append(next); index += 2
                        } else {
                            if (c == '"') inString = false
                            index++
                        }
                    }
                    c == '/' && next == '/' -> { inLineComment = true; index += 2 }
                    c == '/' && next == '*' -> { blockDepth = 1; index += 2 }
                    c == '"' && next == '"' && source.getOrNull(index + 2) == '"' -> {
                        out.append("\"\"\""); inRawString = true; index += 3
                    }
                    c == '"' -> { out.append(c); inString = true; index++ }
                    else -> { out.append(c); index++ }
                }
            }
            return out.toString()
        }
    }
}
