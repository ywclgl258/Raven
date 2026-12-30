package com.raven.app.shared.bridge

import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

class RollbackInspectionTest {
    @Test
    fun bothSidesCanChangeAcrossReopenWithoutOverwritingEitherLibrary() {
        val root = Files.createTempDirectory("raven-v20-rollback").toFile()
        try {
            val schema = checkNotNull(javaClass.getResourceAsStream("/$ROOM_V20_SCHEMA"))
            val sample = verifyRollbackInspection(root, schema.bufferedReader().use { it.readText() }) { file, sql ->
                DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { db ->
                    db.createStatement().use { statement -> sql.forEach { statement.execute(it) } }
                }
            }
            println("rollback rows=10000 $sample")
        } finally {
            check(root.deleteRecursively())
        }
    }
}
