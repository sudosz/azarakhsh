package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The manual editor save contract: a failed save reports localized feedback and keeps the draft,
 * and a successful persist is authoritative even when the alarm scheduling that follows it fails.
 */
class ManualSaveFailureTest {
    private val schedule =
        ManualSchedule(weekly = listOf(WeeklyInterval(setOf(1, 3), ManualInterval(9 * 60, 11 * 60))))

    private fun device(persistFails: Boolean = false, scheduleFails: Boolean = false) =
        object : Platform {
            var persisted: String? = null
            var scheduled = 0
            override val canConnect = true

            override fun read(): String? = persisted

            override fun save(value: String) {
                if (persistFails) throw IllegalStateException("storage write failed")
                persisted = value
            }

            override fun schedule(alerts: List<Alert>) {
                if (scheduleFails) throw IllegalStateException("scheduler down")
                scheduled++
            }

            override fun enabled() = true

            override fun requestNotifications() = Unit

            override fun test(title: String, body: String) = Unit
        }

    @Test
    fun aSuccessfulSaveReportsNoFeedbackAndPersistsTheDraft() {
        var persisted: ManualSchedule? = null
        assertNull(schedule.saveFeedback { persisted = it; true })
        assertEquals(schedule, persisted)
    }

    @Test
    fun aFailedSaveReportsFeedbackWithoutTouchingTheDraft() {
        val draft = schedule
        val before = draft.copy()
        assertEquals(ManualError.SAVE_FAILED, draft.saveFeedback { false })
        // The draft is untouched, so the editor keeps it for the next attempt.
        assertEquals(before, draft)
        assertTrue(draft.isValid())
    }

    @Test
    fun aPersistFailureKeepsTheDraftForASuccessfulRetry() {
        val draft = schedule
        assertEquals(ManualError.SAVE_FAILED, draft.saveFeedback { false })
        var persisted: ManualSchedule? = null
        assertNull(draft.saveFeedback { persisted = it; true })
        assertEquals(draft, persisted)
    }

    @Test
    fun aSchedulingFailureNeverTurnsASuccessfulSaveIntoAnError() {
        val device = device(scheduleFails = true)
        val value = Household(language = Language.EN)
        save(device, value)
        assertEquals(Json.encodeToString(value), device.persisted)
        assertEquals(0, device.scheduled)
    }

    @Test
    fun aPersistenceFailureStillFailsTheSaveAndSchedulesNothing() {
        val device = device(persistFails = true)
        assertFailsWith<IllegalStateException> { save(device, Household(language = Language.EN)) }
        assertNull(device.persisted)
        assertEquals(0, device.scheduled)
    }
}
