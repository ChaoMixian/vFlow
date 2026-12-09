package com.chaomixian.vflow.core.workflow.module.triggers.handlers

import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.TriggerSpec
import com.chaomixian.vflow.core.workflow.model.Workflow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AlarmTriggerSchedulerTest {

    private class FakeAlarmBackend(
        private val canScheduleExactAlarms: Boolean,
        private val exactCallsThrowSecurityException: Boolean = false
    ) : AlarmTriggerScheduler.AlarmBackend {
        val calls = mutableListOf<String>()

        override fun canScheduleExactAlarms(): Boolean {
            calls.add("canScheduleExactAlarms")
            return canScheduleExactAlarms
        }

        override fun setAlarmClock(triggerAtMillis: Long) = recordExactCall("setAlarmClock")

        override fun setExactAndAllowWhileIdle(triggerAtMillis: Long) =
            recordExactCall("setExactAndAllowWhileIdle")

        override fun setExact(triggerAtMillis: Long) = recordExactCall("setExact")

        override fun setAndAllowWhileIdle(triggerAtMillis: Long) {
            calls.add("setAndAllowWhileIdle")
        }

        override fun set(triggerAtMillis: Long) {
            calls.add("set")
        }

        private fun recordExactCall(name: String) {
            calls.add(name)
            if (exactCallsThrowSecurityException) {
                throw SecurityException("Caller needs SCHEDULE_EXACT_ALARM")
            }
        }
    }

    private fun scheduleWith(
        backend: FakeAlarmBackend,
        triggerType: String = "vflow.trigger.interval",
        sdkInt: Int = 36
    ): AlarmTriggerScheduler.ScheduleOutcome =
        AlarmTriggerScheduler.scheduleAlarm(
            triggerType = triggerType,
            triggerAtMillis = 1_800_000_000_000L,
            sdkInt = sdkInt,
            backend = backend
        )

    @Test
    fun `time trigger falls back to inexact alarm when exact permission denied on api 34`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = false)

        val outcome = scheduleWith(
            backend = backend,
            triggerType = "vflow.trigger.time",
            sdkInt = 34
        )

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertTrue(outcome.fallbackReason?.contains("没有精确闹钟权限") == true)
        assertEquals(
            listOf("canScheduleExactAlarms", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `time trigger falls back to inexact alarm when exact permission denied on api 36`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = false)

        val outcome = scheduleWith(
            backend = backend,
            triggerType = "vflow.trigger.time",
            sdkInt = 36
        )

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertEquals(
            listOf("canScheduleExactAlarms", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `time trigger catches security exception from exact alarm and falls back`() {
        val backend = FakeAlarmBackend(
            canScheduleExactAlarms = true,
            exactCallsThrowSecurityException = true
        )

        val outcome = scheduleWith(
            backend = backend,
            triggerType = "vflow.trigger.time",
            sdkInt = 36
        )

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertTrue(outcome.fallbackReason?.contains("撤销") == true)
        assertTrue(outcome.fallbackReason?.contains("SCHEDULE_EXACT_ALARM") == true)
        assertEquals(
            listOf("canScheduleExactAlarms", "setAlarmClock", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `interval trigger falls back to inexact alarm when exact permission denied on api 34`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = false)

        val outcome = scheduleWith(backend = backend, sdkInt = 34)

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertTrue(outcome.fallbackReason?.contains("没有精确闹钟权限") == true)
        assertEquals(
            listOf("canScheduleExactAlarms", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `interval trigger falls back to inexact alarm when exact permission denied on api 36`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = false)

        val outcome = scheduleWith(backend = backend, sdkInt = 36)

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertEquals(
            listOf("canScheduleExactAlarms", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `interval trigger catches security exception from exact alarm and falls back`() {
        val backend = FakeAlarmBackend(
            canScheduleExactAlarms = true,
            exactCallsThrowSecurityException = true
        )

        val outcome = scheduleWith(backend = backend, sdkInt = 36)

        assertEquals(AlarmTriggerScheduler.ScheduleMode.INEXACT_FALLBACK, outcome.mode)
        assertTrue(outcome.fallbackReason?.contains("撤销") == true)
        assertTrue(outcome.fallbackReason?.contains("SCHEDULE_EXACT_ALARM") == true)
        assertEquals(
            listOf("canScheduleExactAlarms", "setExactAndAllowWhileIdle", "setAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `time trigger keeps alarm clock when exact permission granted`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = true)

        val outcome = scheduleWith(
            backend = backend,
            triggerType = "vflow.trigger.time",
            sdkInt = 36
        )

        assertEquals(AlarmTriggerScheduler.ScheduleMode.EXACT, outcome.mode)
        assertEquals(listOf("canScheduleExactAlarms", "setAlarmClock"), backend.calls)
    }

    @Test
    fun `interval trigger keeps exact idle alarm when exact permission granted`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = true)

        val outcome = scheduleWith(backend = backend, sdkInt = 36)

        assertEquals(AlarmTriggerScheduler.ScheduleMode.EXACT, outcome.mode)
        assertEquals(
            listOf("canScheduleExactAlarms", "setExactAndAllowWhileIdle"),
            backend.calls
        )
    }

    @Test
    fun `pre api 31 keeps exact behavior without permission check`() {
        val backend = FakeAlarmBackend(canScheduleExactAlarms = false)

        val outcome = scheduleWith(
            backend = backend,
            triggerType = "vflow.trigger.time",
            sdkInt = 30
        )

        assertEquals(AlarmTriggerScheduler.ScheduleMode.EXACT, outcome.mode)
        assertEquals(listOf("setAlarmClock"), backend.calls)
    }

    @Test
    fun `time trigger schedules next matching weekday`() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 21, 10, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val trigger = TriggerSpec(
            workflow = Workflow(id = "workflow-1", name = "Morning Alarm"),
            step = ActionStep(
                id = "trigger-1",
                moduleId = "vflow.trigger.time",
                parameters = mapOf(
                    "time" to "09:00",
                    "days" to listOf(Calendar.WEDNESDAY)
                )
            )
        )

        val next = AlarmTriggerScheduler.calculateNextTriggerTime(trigger, now)

        assertNotNull(next)
        assertEquals(Calendar.WEDNESDAY, next!!.get(Calendar.DAY_OF_WEEK))
        assertEquals(9, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, next.get(Calendar.MINUTE))
        assertEquals(2026, next.get(Calendar.YEAR))
        assertEquals(Calendar.APRIL, next.get(Calendar.MONTH))
        assertEquals(22, next.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `interval trigger schedules next hour based on interval`() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 21, 10, 15, 48)
            set(Calendar.MILLISECOND, 512)
        }
        val trigger = TriggerSpec(
            workflow = Workflow(id = "workflow-2", name = "Hourly Poll"),
            step = ActionStep(
                id = "trigger-2",
                moduleId = "vflow.trigger.interval",
                parameters = mapOf(
                    "interval" to 2L,
                    "unit" to "hour"
                )
            )
        )

        val next = AlarmTriggerScheduler.calculateNextTriggerTime(trigger, now)

        assertNotNull(next)
        assertEquals(12, next!!.get(Calendar.HOUR_OF_DAY))
        assertEquals(15, next.get(Calendar.MINUTE))
        assertEquals(0, next.get(Calendar.SECOND))
        assertEquals(0, next.get(Calendar.MILLISECOND))
    }

    @Test
    fun `interval trigger supports seconds`() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 21, 10, 15, 48)
            set(Calendar.MILLISECOND, 512)
        }
        val trigger = TriggerSpec(
            workflow = Workflow(id = "workflow-4", name = "Second Poll"),
            step = ActionStep(
                id = "trigger-4",
                moduleId = "vflow.trigger.interval",
                parameters = mapOf(
                    "interval" to 5L,
                    "unit" to "second"
                )
            )
        )

        val next = AlarmTriggerScheduler.calculateNextTriggerTime(trigger, now)

        assertNotNull(next)
        assertEquals(10, next!!.get(Calendar.HOUR_OF_DAY))
        assertEquals(15, next.get(Calendar.MINUTE))
        assertEquals(53, next.get(Calendar.SECOND))
        assertEquals(0, next.get(Calendar.MILLISECOND))
    }

    @Test
    fun `interval trigger rejects non positive interval`() {
        val now = Calendar.getInstance()
        val trigger = TriggerSpec(
            workflow = Workflow(id = "workflow-3", name = "Broken"),
            step = ActionStep(
                id = "trigger-3",
                moduleId = "vflow.trigger.interval",
                parameters = mapOf(
                    "interval" to 0L,
                    "unit" to "minute"
                )
            )
        )

        val next = AlarmTriggerScheduler.calculateNextTriggerTime(trigger, now)

        assertNull(next)
    }
}
