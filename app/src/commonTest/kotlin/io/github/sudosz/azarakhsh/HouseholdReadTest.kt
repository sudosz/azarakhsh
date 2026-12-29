package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The failed-load contract behind the interactive read gate: a read error is never reported as an
 * empty household, so callers can retry instead of persisting an empty state over real saved data.
 */
class HouseholdReadTest {
    private class Device(
        private var data: String? = null,
        private val throwOnRead: Boolean = false,
        private val nullWithError: Boolean = false,
        private var transientFailures: Int = 0,
    ) : Platform {
        override val canConnect = true

        override fun read(): String? {
            if (transientFailures > 0) {
                transientFailures--
                throw IllegalStateException("transient read failure")
            }
            if (throwOnRead) throw IllegalStateException("storage unreadable")
            return data
        }

        override fun readFailed(): Boolean = nullWithError

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = true

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val payload = Json.encodeToString(Household(language = Language.EN, demo = false))

    @Test
    fun nothingSavedIsAbsentAndDistinctFromAReadError() {
        assertEquals(HouseholdRead.Absent, readHousehold(Device()))
        // A keychain-style failure reports null data but must surface as a failure to retry.
        assertEquals(HouseholdRead.Failed, readHousehold(Device(nullWithError = true)))
    }

    @Test
    fun aThrowingReadIsFailed() {
        assertEquals(HouseholdRead.Failed, readHousehold(Device(throwOnRead = true)))
    }

    @Test
    fun corruptPayloadIsFailedNeverAnEmptyHousehold() {
        assertEquals(HouseholdRead.Failed, readHousehold(Device("{not json")))
        assertIs<HouseholdRead.Failed>(readHousehold(Device("""{"places":{}}""")))
    }

    @Test
    fun aValidPayloadLoads() {
        val read = assertIs<HouseholdRead.Loaded>(readHousehold(Device(payload)))
        assertEquals(Language.EN, read.value.language)
        assertTrue(read.value.places.isEmpty())
    }

    @Test
    fun aTransientFailureRecoversByRetryingTheRead() {
        val device = Device(data = payload, transientFailures = 1)
        assertIs<HouseholdRead.Failed>(readHousehold(device))
        val recovered = assertIs<HouseholdRead.Loaded>(readHousehold(device))
        assertEquals(Language.EN, recovered.value.language)
    }

    @Test
    fun firstRunSignInUsesAnEmptyBaseOnlyWhenStorageIsGenuinelyAbsent() {
        val empty = assertNotNull(readHousehold(Device()).orEmptyIfAbsent())
        assertEquals(Household(theme = ThemeMode.SYSTEM), empty)
        // A failed read must never become the basis of a fresh sign-in that persists over data.
        assertNull(readHousehold(Device(nullWithError = true)).orEmptyIfAbsent())
        assertNull(readHousehold(Device(throwOnRead = true)).orEmptyIfAbsent())
        assertNull(readHousehold(Device("{broken")).orEmptyIfAbsent())
        val loaded = assertNotNull(readHousehold(Device(payload)).orEmptyIfAbsent())
        assertEquals(Language.EN, loaded.language)
    }

    @Test
    fun lenientLoadFailsClosedOnAReportedReadError() {
        assertFailsWith<IllegalStateException> { load(Device(nullWithError = true)) }
        assertEquals(Household(theme = ThemeMode.SYSTEM), load(Device()))
    }
}
