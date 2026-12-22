package io.github.sudosz.azarakhsh

import kotlin.test.*

class DelayedAlertTest {
    private val now = 1_790_000_000_000L
    private val state = Household().simulate(now).copy(notify = true, testAt = now + 60_000)
    private val queued = state.alerts(now)

    @Test
    fun resumeFiveSecondsLateRecoversOnlyTheUndeliveredAlert() {
        val resumed = now + 65_000
        assertEquals(listOf(queued.first()), state.dueAlerts(queued, resumed))
        assertTrue(state.dueAlerts(queued.drop(1), resumed).isEmpty())
        assertTrue(state.dueAlerts(queued, now + 60_000).isEmpty())
    }

    @Test
    fun cancellationReschedulingAndDisablingWinOverLateDelivery() {
        val resumed = now + 65_000
        assertTrue(state.copy(testAt = null).dueAlerts(queued, resumed).isEmpty())
        assertTrue(state.copy(testAt = now + 120_000).dueAlerts(queued, resumed).isEmpty())
        assertTrue(state.copy(notify = false).dueAlerts(queued, resumed).isEmpty())
        assertTrue(state.reset().dueAlerts(queued, resumed).isEmpty())
    }

    @Test
    fun delayedOutageReminderExpiresAfterFiveMinutes() {
        val alert = queued[1]
        assertEquals(listOf(alert), state.dueAlerts(queued, alert.at + 1))
        assertTrue(state.dueAlerts(queued, alert.at + 300_000).isEmpty())
    }
}
