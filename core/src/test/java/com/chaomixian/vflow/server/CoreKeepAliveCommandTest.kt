package com.chaomixian.vflow.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreKeepAliveCommandTest {

    @Test
    fun `app watcher restarts trigger service as a foreground service`() {
        val coreSource = coreSource()

        assertTrue(coreSource.contains("am start-foreground-service -n"))
        assertFalse(coreSource.contains("am start-service -n"))
    }

    @Test
    fun `both watchers use the shared retry policy without a max-attempt break`() {
        val coreSource = coreSource()
        val appSource = File(
            findRepoRoot(),
            "app/src/main/java/com/chaomixian/vflow/services/TriggerService.kt"
        ).readText()

        assertTrue(coreSource.contains("KeepAliveRetryPolicy.nextDelay"))
        assertTrue(appSource.contains("KeepAliveRetryPolicy.nextDelay"))
        assertFalse(coreSource.contains("Max restart attempts reached"))
        assertFalse(appSource.contains("Max restart attempts reached"))
    }

    private fun coreSource(): String =
        File(
            findRepoRoot(),
            "core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt"
        ).readText()

    private fun findRepoRoot(): File {
        var directory: File? = File(".").absoluteFile
        while (directory != null) {
            if (File(directory, "settings.gradle.kts").isFile &&
                File(directory, "core/src/main").isDirectory &&
                File(directory, "app/src/main").isDirectory
            ) {
                return directory
            }
            directory = directory.parentFile
        }
        error("Unable to locate repository root from ${File(".").absolutePath}")
    }
}
