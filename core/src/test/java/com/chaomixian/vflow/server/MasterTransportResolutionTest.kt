package com.chaomixian.vflow.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MasterTransportResolutionTest {
    @Test
    fun `no transport argument defaults to both`() {
        assertEquals(MasterTransport.BOTH, resolveMasterTransport(emptyArray()))
        assertNull(resolveMasterTransportDecision(emptyArray()).explicitValue)
    }

    @Test
    fun `explicit tcp is recognized`() {
        val decision = resolveMasterTransportDecision(arrayOf("--ipc-transport", "tcp"))
        assertEquals(MasterTransport.TCP, decision.transport)
        assertEquals("tcp", decision.explicitValue)
        assertTrue(decision.recognized)
        assertFalse(decision.transport.usesUnixWorker)
    }

    @Test
    fun `explicit unix is recognized`() {
        val decision = resolveMasterTransportDecision(arrayOf("--ipc-transport", "unix"))
        assertEquals(MasterTransport.UNIX, decision.transport)
        assertEquals("unix", decision.explicitValue)
        assertTrue(decision.recognized)
        assertTrue(decision.transport.usesUnixWorker)
    }

    @Test
    fun `explicit both is recognized`() {
        val decision = resolveMasterTransportDecision(arrayOf("--ipc-transport", "BOTH"))
        assertEquals(MasterTransport.BOTH, decision.transport)
        assertEquals("BOTH", decision.explicitValue)
        assertTrue(decision.recognized)
        assertTrue(decision.transport.usesUnixWorker)
    }

    @Test
    fun `unknown value falls back to both and is reported`() {
        val decision = resolveMasterTransportDecision(arrayOf("--ipc-transport", "udp"))
        assertEquals(MasterTransport.BOTH, decision.transport)
        assertEquals("udp", decision.explicitValue)
        assertFalse(decision.recognized)
    }

    @Test
    fun `resolver ignores unrelated arguments`() {
        assertEquals(
            MasterTransport.UNIX,
            resolveMasterTransport(arrayOf("--app-package", "com.example", "--ipc-transport", "unix"))
        )
        assertEquals(
            MasterTransport.BOTH,
            resolveMasterTransport(arrayOf("--app-package", "com.example"))
        )
    }
}
