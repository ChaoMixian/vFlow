package com.chaomixian.vflow.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MainThreadUiDispatcherTest {

    @Test
    fun `ui action waits for the main thread dispatcher`() {
        var pending: (() -> Unit)? = null
        var actionRan = false
        val dispatcher = MainThreadUiDispatcher(post = { pending = it })

        dispatcher.dispatch { actionRan = true }

        assertFalse(actionRan)
        pending?.invoke()
        assertTrue(actionRan)
    }

    @Test
    fun `ui exceptions are reported instead of escaping`() {
        val errors = mutableListOf<Throwable>()
        val expected = IllegalStateException("toast failed")
        val dispatcher = MainThreadUiDispatcher(
            post = { it() },
            onError = { errors += it }
        )

        dispatcher.dispatch { throw expected }

        assertEquals(1, errors.size)
        assertSame(expected, errors.single())
    }

    @Test
    fun `dispatcher failures are reported instead of escaping`() {
        val errors = mutableListOf<Throwable>()
        val expected = IllegalStateException("main looper unavailable")
        val dispatcher = MainThreadUiDispatcher(
            post = { throw expected },
            onError = { errors += it }
        )

        dispatcher.dispatch { }

        assertSame(expected, errors.single())
    }
}
