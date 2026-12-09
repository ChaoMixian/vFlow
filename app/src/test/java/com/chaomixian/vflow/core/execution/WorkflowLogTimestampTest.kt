package com.chaomixian.vflow.core.execution

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkflowLogTimestampTest {
    @Test
    fun `concurrent workflow timestamps match the legacy local format`() {
        val timestamps = List(1024) { 1_700_000_000_000L + it * 60_013_037L }
        val legacy = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
        val expected = timestamps.map { legacy.format(Date(it)) }
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(8)

        try {
            val tasks = List(8) { worker ->
                workers.submit {
                    start.await()
                    for (index in timestamps.indices) {
                        val sample = (index + worker * 127) % timestamps.size
                        assertEquals(expected[sample], WorkflowExecutor.formatLogTimestamp(timestamps[sample]))
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            workers.shutdownNow()
        }
    }
}
