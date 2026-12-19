package com.raven.app.feature.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.0 gate: the Tabletop lower half reads as its own folded surface, separated by a hairline. */
class PlayerTabletopFoldSurfaceTest {

    private fun playerSource(fileName: String): String {
        val candidates = listOf(File("."), File("feature/player"), File("../feature/player"))
        val root = candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/player sources from cwd=${System.getProperty("user.dir")}")
        val file = File(root, "src/main/kotlin/com/raven/app/feature/player/$fileName")
        check(file.isFile) { "Missing source $fileName" }
        return file.readText()
    }

    @Test
    fun tabletopDeckUsesItsOwnSurfaceWithAFoldDivider() {
        val source = playerSource("PlayerTabletopDeck.kt")
        assertTrue("tabletop deck must use its own surface", source.contains("background(colors.surface1)"))
        assertTrue("tabletop deck must separate the folded half with a hairline", source.contains("HorizontalDivider"))
    }
}