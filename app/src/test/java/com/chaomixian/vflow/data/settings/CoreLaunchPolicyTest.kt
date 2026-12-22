package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLaunchPolicyTest {

    @Test
    fun `no preference with root only chooses root`() {
        val decision = CoreLaunchPolicy.decide(
            preference = null,
            rootAvailable = true,
            shizukuAvailable = false
        )

        assertEquals(CoreLaunchMode.ROOT, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_NO_PREFERENCE_ROOT_AVAILABLE,
            decision.reason
        )
    }

    @Test
    fun `no preference with shizuku only chooses shizuku`() {
        val decision = CoreLaunchPolicy.decide(
            preference = null,
            rootAvailable = false,
            shizukuAvailable = true
        )

        assertEquals(CoreLaunchMode.SHIZUKU, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_NO_PREFERENCE_SHIZUKU_DEFAULT,
            decision.reason
        )
    }

    @Test
    fun `root preference stays root when root is available`() {
        val decision = CoreLaunchPolicy.decide(
            preference = CoreLaunchMode.ROOT,
            rootAvailable = true,
            shizukuAvailable = true
        )

        assertEquals(CoreLaunchMode.ROOT, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_PREFERENCE_ROOT_AVAILABLE,
            decision.reason
        )
    }

    @Test
    fun `root preference falls back to shizuku when root is unavailable`() {
        val decision = CoreLaunchPolicy.decide(
            preference = CoreLaunchMode.ROOT,
            rootAvailable = false,
            shizukuAvailable = true
        )

        assertEquals(CoreLaunchMode.SHIZUKU, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_PREFERENCE_ROOT_FALLBACK_SHIZUKU,
            decision.reason
        )
    }

    @Test
    fun `shizuku preference falls back to root when shizuku is unavailable`() {
        val decision = CoreLaunchPolicy.decide(
            preference = CoreLaunchMode.SHIZUKU,
            rootAvailable = true,
            shizukuAvailable = false
        )

        assertEquals(CoreLaunchMode.ROOT, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_PREFERENCE_SHIZUKU_FALLBACK_ROOT,
            decision.reason
        )
    }

    @Test
    fun `neither capability keeps the saved preference and reports why`() {
        val rootDecision = CoreLaunchPolicy.decide(
            preference = CoreLaunchMode.ROOT,
            rootAvailable = false,
            shizukuAvailable = false
        )
        val shizukuDecision = CoreLaunchPolicy.decide(
            preference = CoreLaunchMode.SHIZUKU,
            rootAvailable = false,
            shizukuAvailable = false
        )

        assertEquals(CoreLaunchMode.ROOT, rootDecision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_PREFERENCE_ROOT_NEITHER_AVAILABLE,
            rootDecision.reason
        )
        assertEquals(CoreLaunchMode.SHIZUKU, shizukuDecision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_PREFERENCE_SHIZUKU_NEITHER_AVAILABLE,
            shizukuDecision.reason
        )
        assertTrue(rootDecision.reason.isNotBlank())
        assertTrue(shizukuDecision.reason.isNotBlank())
    }

    @Test
    fun `no preference with neither capability defaults to shizuku`() {
        val decision = CoreLaunchPolicy.decide(
            preference = null,
            rootAvailable = false,
            shizukuAvailable = false
        )

        assertEquals(CoreLaunchMode.SHIZUKU, decision.mode)
        assertEquals(
            CoreLaunchPolicy.REASON_NO_PREFERENCE_NEITHER_AVAILABLE,
            decision.reason
        )
    }
}
