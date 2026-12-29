package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The manual editor save contract: a failed save reports localized feedback and keeps the draft,
 * and an interactive persist is authoritative with an explicit outcome when the reminder scheduling
 * that follows it fails. Background sync keeps the strict save() behavior.
 */
class ManualSaveFailureTest {
    private val schedule =
        ManualSchedule(
            weekly = listOf(WeeklyInterval(setOf(1, 3), ManualInterval(9 * 60, 11 * 60))),
        )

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

    private val household = Household(language = Language.EN)

    @Test
    fun aSuccessfulSaveReportsNoFeedbackAndPersistsTheDraft() {
        var persisted: ManualSchedule? = null
        assertNull(
            schedule.saveFeedback {
                persisted = it
                true
            },
        )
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
        assertNull(
            draft.saveFeedback {
                persisted = it
                true
            },
        )
        assertEquals(draft, persisted)
    }

    @Test
    fun anInteractiveSavePersistsAndReportsWhenSchedulingFails() {
        val device = device(scheduleFails = true)
        assertEquals(SaveOutcome.SCHEDULING_FAILED, saveInteractive(device, household))
        assertEquals(Json.encodeToString(household), device.persisted)
        assertEquals(0, device.scheduled)
    }

    @Test
    fun anInteractiveSaveReportsSavedWhenSchedulingSucceeds() {
        val device = device()
        assertEquals(SaveOutcome.SAVED, saveInteractive(device, household))
        assertEquals(Json.encodeToString(household), device.persisted)
        assertEquals(1, device.scheduled)
    }

    @Test
    fun aPersistenceFailureStillFailsTheSaveAndSchedulesNothing() {
        val device = device(persistFails = true)
        assertFailsWith<IllegalStateException> { saveInteractive(device, household) }
        assertNull(device.persisted)
        assertEquals(0, device.scheduled)
    }

    @Test
    fun backgroundSaveStillPropagatesSchedulingFailures() {
        val device = device(scheduleFails = true)
        assertFailsWith<IllegalStateException> { save(device, household) }
        assertEquals(Json.encodeToString(household), device.persisted)
        assertEquals(0, device.scheduled)
    }
}
