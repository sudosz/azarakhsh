package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DemoAlertTest {
    private val now = 1_790_000_000_000L
    private val demo = Household().simulate(now).copy(notify = true)

    @Test
    fun testReminderSurvivesReloadAndDoesNotChangeTheOutagePlan() {
        val original = demo.alerts(now)
        val scheduled = demo.copy(testAt = now + 60_000)
        val restored = Json.decodeFromString<Household>(Json.encodeToString(scheduled))
        val reminders = restored.alerts(now)
        assertEquals(now + 60_000, reminders.first().at)
        assertEquals(original, reminders.drop(1))
        assertEquals(reminders.first(), restored.alerts(now + 60_000).first())
        assertEquals(original, restored.alerts(now + 60_001))
    }

    @Test
    fun testReminderRequiresAnEnabledDemoAndCanBeCancelled() {
        val scheduled = demo.copy(testAt = now + 60_000)
        assertEquals(demo.alerts(now), scheduled.copy(testAt = null).alerts(now))
        assertTrue(scheduled.copy(notify = false).alerts(now).isEmpty())
        assertTrue(scheduled.reset().alerts(now).isEmpty())
        assertEquals(demo.copy(demo = false).alerts(now), scheduled.copy(demo = false).alerts(now))
    }
}
