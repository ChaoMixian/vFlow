package com.chaomixian.vflow.data.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ListPrefsStorageAccessTest {
    @Test
    fun `folder and tile managers delegate list storage to JsonPrefsListStore`() {
        val sourceRoot = listOf(
            File("src/main/java"),
            File("../app/src/main/java")
        ).firstOrNull { it.isDirectory }
            ?: error("Unable to locate app main sources from ${File(".").absolutePath}")

        val managers = sourceRoot.walkTopDown()
            .filter { it.isFile && it.name in setOf("FolderManager.kt", "TileManager.kt") }
            .toList()
        assertEquals(2, managers.size)

        val forbidden = listOf(
            "\"vflow_folders\"",
            "'vflow_folders'",
            "\"vflow_tiles\"",
            "'vflow_tiles'",
            "TypeToken<List<"
        )
        val offenders = managers
            .filter { file -> file.readText().let { text -> forbidden.any(text::contains) } }
            .map { it.relativeTo(sourceRoot).invariantSeparatorsPath }

        assertTrue(
            "Folder/Tile managers must delegate list prefs to JsonPrefsListStore: $offenders",
            offenders.isEmpty()
        )
    }
}
