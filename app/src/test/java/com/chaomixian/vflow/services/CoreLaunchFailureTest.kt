package com.chaomixian.vflow.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CoreLaunchFailureTest {

    @Test
    fun `missing storage permission is classified before touching the dex`() {
        assertEquals(
            CoreLaunchFailure.STORAGE_PERMISSION_MISSING,
            classifyDexDeployFailure(storageGranted = false, error = null, deployedSize = null)
        )
    }

    @Test
    fun `copy errors and empty output are reported as deploy failures`() {
        assertEquals(
            CoreLaunchFailure.DEX_DEPLOY_FAILED,
            classifyDexDeployFailure(storageGranted = true, error = IOException("no space"), deployedSize = null)
        )
        assertEquals(
            CoreLaunchFailure.DEX_DEPLOY_FAILED,
            classifyDexDeployFailure(storageGranted = true, error = null, deployedSize = 0L)
        )
    }

    @Test
    fun `successful deploy has no failure`() {
        assertNull(
            classifyDexDeployFailure(storageGranted = true, error = null, deployedSize = 4096L)
        )
    }

    @Test
    fun `every failure has a user readable message`() {
        CoreLaunchFailure.entries.forEach { failure ->
            assertNotEquals(0, failure.messageRes())
        }
        assertTrue(CoreLaunchFailure.STORAGE_PERMISSION_MISSING.usesDetail().not())
        assertTrue(CoreLaunchFailure.LOG_DIRECTORY_UNAVAILABLE.usesDetail().not())
        assertTrue(CoreLaunchFailure.DEX_DEPLOY_FAILED.usesDetail())
        assertTrue(CoreLaunchFailure.UNEXPECTED.usesDetail())
    }
}
