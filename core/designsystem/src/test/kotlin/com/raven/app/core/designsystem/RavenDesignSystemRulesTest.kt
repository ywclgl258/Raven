package com.raven.app.core.designsystem

import androidx.compose.ui.text.font.FontWeight
import com.raven.app.core.designsystem.theme.RavenTypography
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
    fun noLegacyR34vPinkInMainSourcesAndRes() {
        val pattern = Regex("""(?:0x(?:FF)?FF8DB4\b|#(?:FF)?FF8DB4\b)""", RegexOption.IGNORE_CASE)
        val kotlinRoots = buildList {
            add(File(repoRoot, "app/src/main/kotlin"))
            add(File(repoRoot, DESIGN_SYSTEM_MAIN_DIR))
            add(File(repoRoot, "core/media/src/main/kotlin"))
            File(repoRoot, "feature").listFiles { it.isDirectory }.orEmpty()
                .map { File(it, "src/main/kotlin") }
                .filter(File::isDirectory)
                .forEach(::add)
        }
        val resRoots = buildList {
            add(File(repoRoot, "app/src/main/res"))
            add(File(repoRoot, "core/designsystem/src/main/res"))
            File(repoRoot, "feature").listFiles { it.isDirectory }.orEmpty()
                .map { File(it, "src/main/res") }
                .filter(File::isDirectory)
                .forEach(::add)
        }
        val kotlinViolations = kotlinRoots.flatMap(::collectKotlinFiles).filter { file ->
            val raw = file.readText()
            pattern.containsMatchIn(raw) || pattern.containsMatchIn(stripKotlinComments(raw))
        }
        val xmlViolations = resRoots.flatMap { root ->
            if (!root.isDirectory) emptyList()
            else root.walkTopDown().filter { it.isFile && it.extension == "xml" }.sortedBy { it.path }.toList()
        }.filter { file -> pattern.containsMatchIn(file.readText()) }
        assertNoViolations(
            "Legacy R34V pink hex (#FF8DB4) found in main sources or XML res",
            kotlinViolations + xmlViolations,
        )
    }

    @Test
    fun harmonyOsFontResourceAndLicenseAreIntact() {
        val font = File(repoRoot, "core/designsystem/src/main/res/font/harmonyos_sans_sc.ttf")
        assertTrue("HarmonyOS Sans SC font missing: ${font.path}", font.isFile && font.length() > 1_000_000L)
        val license = File(repoRoot, "core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt")
        assertTrue("HarmonyOS Sans license missing: ${license.path}", license.isFile)
        val licenseText = license.readText(Charsets.UTF_8)
        assertTrue("HarmonyOS Sans license must mention HarmonyOS Sans", licenseText.contains("HarmonyOS Sans"))
        val settingsSheets = File(repoRoot, "feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt")
        assertTrue("SettingsSheets must disclose HarmonyOS Sans Fonts", settingsSheets.readText().contains("HarmonyOS Sans Fonts"))
    }

    @Test
    fun noHardcodedHexColorInDesignSystemComponents() {
        val pattern = Regex("""\bColor\s*\(\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]+\b""")
        val violations = componentSources().filter { pattern.containsMatchIn(stripKotlinComments(it.readText())) }
        assertNoViolations("Hardcoded Color(0x...) found in core/designsystem/component", violations)
    }

    @Test
    fun noHardcodedHexColorOutsideThemeColorTables() {
        val pattern = Regex("""\bColor\s*\(\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]+\b""")
        val root = File(repoRoot, DESIGN_SYSTEM_MAIN_DIR)
        val violations = collectKotlinFiles(root).filter { file ->
            !file.path.replace('\\', '/').contains("/theme/") &&
                pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations("Hardcoded Color(0x...) outside theme color tables", violations)
    }

    @Test
    fun designSystemFilesStayWithinLineBudget() {
        val root = File(repoRoot, DESIGN_SYSTEM_MAIN_DIR)
        val violations = collectKotlinFiles(root)
            .filter { !it.isPureDataTable() }
            .map { it to it.effectiveLineCount() }
            .filter { (_, lines) -> lines > FILE_LINE_LIMIT }
            .map { (file, lines) -> "${file.relativeTo(repoRoot).path.replace('\\', '/')} ($lines lines)" }
        assertTrue(
            "Design system sources exceed $FILE_LINE_LIMIT lines:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun designSystemComposablesStayWithinLineBudget() {
        val root = File(repoRoot, DESIGN_SYSTEM_MAIN_DIR)
        val violations = collectKotlinFiles(root).flatMap { file ->
            oversizedComposables(file).map { (name, lines) ->
                "${file.relativeTo(repoRoot).path.replace('\\', '/')}::$name ($lines lines)"
            }
        }
        assertTrue(
            "Composables exceed $COMPOSABLE_LINE_LIMIT lines:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun bareMaterial3ControlsConfinedToBridgeFiles() {
        val pattern = Regex(
            """\b(?:Button|OutlinedButton|TextButton|IconButton|FilledTonalButton|ElevatedButton|""" +
                """FloatingActionButton|FilterChip|AlertDialog|ModalBottomSheet|LinearProgressIndicator|""" +
                """CircularProgressIndicator|SnackbarHost)\s*\(""",
        )
        val violations = componentSources().filter { file ->
            val base = file.nameWithoutExtension
            bareM3BridgePrefixes.none { base.startsWith(it) } &&
                pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations(
            "Bare Material3 controls are only allowed in canonical Raven wrapper files",
            violations,
        )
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
        val allowed = setOf(
            "RavenImage.kt",
            "RavenSafeCover.kt",
            "RavenWindowBlur.kt",
            "RavenOpticalSurface.kt",
            "RavenGlassRefractionShader.kt",
        )
        val pattern = Regex("""\bRenderEffect\s*\.\s*(?:createBlurEffect|createRuntimeShaderEffect)\b""")
        val violations = designSystemAndFeatureSources().filter { file ->
            file.name !in allowed && pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations("RenderEffect blur / runtime-shader effect outside authorized gate files", violations)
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
            "AudioWorkBody.kt",
            "AudioWorkScreen.kt",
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

    @Test
    fun featureModulesMustNotUseBlockingTutorialDialogs() {
        val pattern = Regex("""\bRavenFeatureTutorialDialog\s*\(""")
        val violations = featureMainSources().filter { file ->
            pattern.containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations(
            "Blocking RavenFeatureTutorialDialog is forbidden by v3.2 8.4; use non-blocking inline banners",
            violations,
        )
    }

    @Test
    fun noInstructionalOperationManualsInHeaderSlots() {
        val instructionalPhrases = listOf(
            "点击直达",
            "点击跳转",
            "点击直接",
            "长按看",
            "轻点切换",
            "长按拖动",
            "右侧删除",
        )
        val assignment = Regex("(subtitle|selectHint)\\s*=\\s*\"([^\"]*)\"")
        val violations = featureMainSources().flatMap { file ->
            val code = stripKotlinComments(file.readText())
            assignment.findAll(code).mapNotNull { match ->
                val literal = match.groupValues[2]
                instructionalPhrases.firstOrNull { literal.contains(it) }?.let { phrase ->
                    "${file.relativeTo(repoRoot).path.replace('\\', '/')} :: ${match.value.trim()} [$phrase]"
                }
            }.toList()
        }
        assertTrue(
            "Instructional operation manuals in header/sheet subtitle slots are forbidden by v3.2 8.4:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noEaseInEnterEasingInDesignSystemOrFeatures() {
        val pattern = Regex("""\b(?:EaseIn|FastOutSlowInEasing|LinearOutSlowInEasing)\b""")
        val enterTokens = listOf("EnterTransition", "enterTransition", ".enter", "enter =", "slideIn", "fadeIn", "expandVertically", "expandHorizontally", "scaleIn")
        val violations = designSystemAndFeatureSources().filter { file ->
            val code = stripKotlinComments(file.readText())
            pattern.containsMatchIn(code) && enterTokens.any { code.contains(it) }
        }
        assertNoViolations("Ease-in enter curves are forbidden by v4.0; use FluidEaseOut", violations)
    }

    @Test
    fun noScaleZeroAnimationsInDesignSystemOrFeatures() {
        val pattern = Regex("""scale(?:In|Out)\s*\([^)]*(?:initial|target)Scale\s*=\s*0(?:\.0+)?f""")
        val violations = designSystemAndFeatureSources().filter {
            pattern.containsMatchIn(stripKotlinComments(it.readText()))
        }
        assertNoViolations("scale(0f) animations are forbidden by v4.0; start at >= 0.90f", violations)
    }

    @Test
    fun smallTypographyNeverUsesThinWeights() {
        val thinWeights = setOf(
            FontWeight.Thin,
            FontWeight.ExtraLight,
            FontWeight.Light,
        )
        val allStyles = listOf(
            RavenTypography.displayLarge,
            RavenTypography.displayMedium,
            RavenTypography.displaySmall,
            RavenTypography.headlineLarge,
            RavenTypography.headlineMedium,
            RavenTypography.headlineSmall,
            RavenTypography.titleLarge,
            RavenTypography.titleMedium,
            RavenTypography.titleSmall,
            RavenTypography.bodyLarge,
            RavenTypography.bodyMedium,
            RavenTypography.bodySmall,
            RavenTypography.labelLarge,
            RavenTypography.labelMedium,
            RavenTypography.labelSmall,
        )
        val offenders = allStyles.filter { style ->
            style.fontSize.value <= 14f && style.fontWeight in thinWeights
        }
        assertTrue("Typography <= 14sp must not use Thin/ExtraLight/Light: $offenders", offenders.isEmpty())
    }

    @Test
    fun avatarUsesRequiredSizeToPreventSqueeze() {
        val file = File(repoRoot, "$COMPONENT_DIR/RavenAvatar.kt")
        assertTrue("RavenAvatar.kt must exist", file.isFile)
        val code = stripKotlinComments(file.readText())
        assertTrue("RavenAvatar must lock its size via Modifier.requiredSize(size.dp)", code.contains("requiredSize("))
        assertTrue("RavenAvatar must not use Modifier.size(size.dp)", !code.contains(".size(size.dp)"))
    }

    @Test
    fun glassLayerStaysConfinedToFunctionalChrome() {
        val contentLayerFiles = setOf(
            "RavenVideoCard.kt",
            "RavenGalleryCard.kt",
            "RavenMediaCard.kt",
            "RavenMediaCardShared.kt",
            "RavenCompactMediaRow.kt",
            "RavenGroupedRow.kt",
            "RavenDownloadRow.kt",
        )
        val violations = componentSources().filter { file ->
            file.name in contentLayerFiles && Regex("""\b(?:ravenFrostedSurface|RavenFrostedBox|RavenGlassSurface)\b""")
                .containsMatchIn(stripKotlinComments(file.readText()))
        }
        assertNoViolations("Liquid Glass is forbidden on Content Layer cards and list rows", violations)
        val featureRoots = File(repoRoot, "feature").listFiles { it.isDirectory }.orEmpty()
            .map { File(it, "src/main/kotlin") }.filter(File::isDirectory)
        val adHocGlass = featureRoots.flatMap(::collectKotlinFiles).filter {
            Regex("""\bRavenGlassSurface\s*\(""").containsMatchIn(stripKotlinComments(it.readText())) ||
                Regex("""\bRavenGlassVariant\b""").containsMatchIn(stripKotlinComments(it.readText()))
        }
        assertNoViolations("Feature modules must consume design-system chrome instead of ad-hoc glass", adHocGlass)
    }

    @Test
    fun dangerButtonsDefaultToDeleteOutlineIcon() {
        val buttonFile = File(repoRoot, "$COMPONENT_DIR/RavenButton.kt")
        val compatFile = File(repoRoot, "$COMPONENT_DIR/RavenButtonCompat.kt")
        assertTrue(
            "RavenButton.kt must supply DeleteOutline for Danger tone",
            stripKotlinComments(buttonFile.readText()).contains("DeleteOutline"),
        )
        assertTrue(
            "RavenDangerButton must supply DeleteOutline",
            stripKotlinComments(compatFile.readText()).contains("DeleteOutline"),
        )
    }

    private fun featureMainSources(): List<File> {
        val roots = File(repoRoot, "feature").listFiles { file -> file.isDirectory }
            .orEmpty()
            .map { File(it, "src/main/kotlin") }
            .filter(File::isDirectory)
        val files = roots.flatMap(::collectKotlinFiles)
        assertTrue("Expected feature main sources", files.isNotEmpty())
        return files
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

    /** Counts non-blank lines outside top-level package/import statements, matching the redline gate. */
    private fun File.effectiveLineCount(): Int =
        readText().lineSequence().count { line ->
            val trimmed = line.trim()
            trimmed.isNotEmpty() && !trimmed.startsWith("package ") && !trimmed.startsWith("import ")
        }

    /** Pure icon/shader/typography data tables may legitimately exceed the component line budget. */
    private fun File.isPureDataTable(): Boolean {
        val normalized = path.replace('\\', '/')
        return normalized.contains("/icon/") || name in pureDataTableNames
    }

    /**
     * Finds `@Composable` functions whose declaration-through-closing-brace span exceeds the limit.
     * Comments, strings, and char literals are blanked first so braces inside them cannot skew the
     * brace matching. Expression-bodied composables have no brace block and are skipped.
     */
    private fun oversizedComposables(file: File): List<Pair<String, Int>> {
        val code = maskStructure(file.readText())
        val results = mutableListOf<Pair<String, Int>>()
        var searchFrom = 0
        while (true) {
            val annotation = composableToken.find(code, searchFrom) ?: break
            searchFrom = annotation.range.last + 1
            val declaration = funToken.find(code, annotation.range.last + 1) ?: continue
            val between = code.substring(annotation.range.last + 1, declaration.range.first)
            if (between.contains('{') || composableToken.containsMatchIn(between)) continue
            val openParen = code.indexOf('(', declaration.range.first)
            if (openParen < 0) continue
            val closeParen = matchDelimiter(code, openParen, '(', ')') ?: continue
            val bodyStart = code.indexOf('{', closeParen + 1)
            if (bodyStart < 0) continue
            val bodyEnd = matchDelimiter(code, bodyStart, '{', '}') ?: continue
            searchFrom = bodyEnd + 1
            val lines = code.substring(annotation.range.first, bodyEnd + 1).count { it == '\n' } + 1
            if (lines > COMPOSABLE_LINE_LIMIT) results += declaration.groupValues[1] to lines
        }
        return results
    }

    private fun matchDelimiter(code: String, openIndex: Int, open: Char, close: Char): Int? {
        var depth = 0
        var index = openIndex
        while (index < code.length) {
            when (code[index]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        return null
    }

    /** Blanks comments, strings and char literals while preserving offsets and newlines. */
    private fun maskStructure(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        fun blank(char: Char) = out.append(if (char == '\n') '\n' else ' ')
        while (index < source.length) {
            val c = source[index]
            val next = source.getOrNull(index + 1)
            when {
                c == '/' && next == '/' -> while (index < source.length && source[index] != '\n') {
                    blank(source[index]); index++
                }
                c == '/' && next == '*' -> {
                    var depth = 0
                    while (index < source.length) {
                        if (source[index] == '/' && source.getOrNull(index + 1) == '*') {
                            depth++; blank(source[index]); blank(source[index + 1]); index += 2
                        } else if (source[index] == '*' && source.getOrNull(index + 1) == '/') {
                            depth--; blank(source[index]); blank(source[index + 1]); index += 2
                            if (depth == 0) break
                        } else {
                            blank(source[index]); index++
                        }
                    }
                }
                c == '"' && next == '"' && source.getOrNull(index + 2) == '"' -> {
                    repeat(3) { blank(' ') }; index += 3
                    while (index < source.length) {
                        if (source[index] == '"' && source.getOrNull(index + 1) == '"' &&
                            source.getOrNull(index + 2) == '"'
                        ) {
                            repeat(3) { blank(' ') }; index += 3; break
                        }
                        blank(source[index]); index++
                    }
                }
                c == '"' || c == '\'' -> {
                    val quote = c
                    blank(c); index++
                    while (index < source.length) {
                        val current = source[index]
                        if (current == '\\') {
                            blank(current); index++
                            if (index < source.length) { blank(source[index]); index++ }
                        } else if (current == quote) {
                            blank(current); index++; break
                        } else {
                            blank(current); index++
                        }
                    }
                }
                else -> { out.append(c); index++ }
            }
        }
        return out.toString()
    }

    private fun assertNoViolations(message: String, violations: List<File>) {
        if (violations.isEmpty()) return
        val formatted = violations.joinToString("\n") { it.relativeTo(repoRoot).path.replace('\\', '/') }
        assertTrue("$message:\n$formatted", false)
    }

    private companion object {
        const val COMPONENT_DIR = "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component"
        const val DESIGN_SYSTEM_MAIN_DIR = "core/designsystem/src/main/kotlin"
        const val FILE_LINE_LIMIT = 350
        const val COMPOSABLE_LINE_LIMIT = 80

        val composableToken = Regex("""@(?:androidx\.compose\.runtime\.)?Composable\b""")
        val funToken = Regex("""\bfun\s+([A-Za-z_]\w*)\s*[<(]""")

        val pureDataTableNames = setOf(
            "RavenMorphIcons.kt",
            "RavenTypography.kt",
            "RavenAgslShaders.kt",
        )

        val bareM3BridgePrefixes = listOf(
            "RavenBottomSheet",
            "RavenButton",
            "RavenHeroActions",
            "RavenPrimaryButton",
            "RavenSectionHeader",
            "RavenShelfPickerSheet",
            "RavenSnackbar",
        )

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
