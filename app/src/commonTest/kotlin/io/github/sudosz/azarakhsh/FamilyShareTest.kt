package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class FamilyShareTest {
    private val hour = 3_600_000L

    private class FakePlatform(
        var stored: String? = null,
        var failure: Exception? = null,
    ) : Platform {
        var reads = 0

        override fun read(): String? {
            reads++
            failure?.let { throw it }
            return stored
        }

        override fun save(value: String) {
            stored = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = true

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit

        fun persist(household: Household) {
            stored = Json.encodeToString(household)
        }
    }

    private val day0 = LocalDate(2026, 7, 11)
    private val day1 = LocalDate(2026, 7, 12)
    private val day2 = LocalDate(2026, 7, 13)
    private val startOfDay = dayStart(day0)
    private val nextDay = dayStart(day1)
    private val now = startOfDay + 17 * hour
    private val checked = startOfDay + 16 * hour

    private fun place(
        outages: List<Outage>,
        status: SyncStatus = SyncStatus.FRESH,
        checkedAt: Long = checked,
        from: Long = startOfDay,
        until: Long = dayStart(day2),
        issue: FetchIssue? = null,
        name: String = "Private villa",
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed = Feed(Schedule(1, checkedAt, from, until, outages), status),
            name = name,
            account = account,
            issue = issue,
        )

    private fun state(
        places: List<Place>,
        language: Language = Language.EN,
        offline: Boolean = false,
        demo: Boolean = false,
    ) =
        Household(
            language = language,
            places = places,
            offline = offline,
            demo = demo,
        )

    private fun sampleHousehold() =
        state(
            listOf(
                place(
                    listOf(
                        Outage("private-active-id", now - hour, now + hour),
                        Outage("private-future-id", startOfDay + 18 * hour, startOfDay + 19 * hour),
                        Outage(
                            "private-overnight-a",
                            startOfDay + 23 * hour,
                            nextDay + 4 * hour,
                        ),
                        Outage(
                            "private-overnight-b",
                            startOfDay + 23 * hour,
                            nextDay + 4 * hour,
                        ),
                        Outage("private-ended-id", startOfDay + 15 * hour, now),
                        Outage("private-old-id", startOfDay + 8 * hour, startOfDay + 9 * hour),
                    ),
                ),
                place(
                    listOf(
                        Outage(
                            "other-secret-id",
                            startOfDay + 20 * hour,
                            startOfDay + 21 * hour,
                        ),
                    ),
                    name = "Other home",
                    account = Account(token = "OTHER-TOKEN-456", bill = "9999999999999"),
                ),
            ),
        )

    @Test
    fun sharesSameSelectedFreshDedupedWindowsWithTehranDatesAndOvernightEnd() {
        val household = sampleHousehold()
        val selected = household.upcomingOutageWindows(0, now)
        assertNotNull(selected)
        assertEquals(
            listOf(
                startOfDay + 16 * hour to now + hour,
                startOfDay + 18 * hour to startOfDay + 19 * hour,
                startOfDay + 23 * hour to nextDay + 4 * hour,
            ),
            selected.map { it.start to it.end },
        )
        val snapshot = household.familyShareSnapshot(0, now)
        assertNotNull(snapshot)
        assertEquals(0, snapshot.placeIndex)
        assertEquals(snapshot.subject, snapshot.text.lineSequence().first())

        val expected =
            listOf(
                    "Scheduled power outages · Asia/Tehran",
                    "• 11 Jul 2026 · 16:00 – 18:00",
                    "• 11 Jul 2026 · 18:00 – 19:00",
                    "• 11 Jul 2026 23:00 – 12 Jul 2026 04:00",
                    "",
                    Words(Language.EN).familyShareTimeZone,
                    Words(Language.EN).familyShareFooter,
                )
                .joinToString("\n")
        assertEquals(expected, snapshot.text)
        assertEquals("Scheduled power outages · Asia/Tehran", snapshot.subject)
        assertFalse(snapshot.text.contains("20:00"))
        assertFalse(snapshot.text.contains("Sample data"))

        val other = household.familyShareSnapshot(1, now)
        assertNotNull(other)
        assertTrue(other.text.contains("• 11 Jul 2026 · 20:00 – 21:00"))
        assertFalse(other.text.contains("16:00"))
        assertFalse(other.text.contains("23:00"))
        assertEquals(snapshot.text.substringBefore("\n"), other.text.substringBefore("\n"))
    }

    @Test
    fun localizesPreviewForEachLanguageWithTehranTimezoneAndDemoMarking() {
        val household = sampleHousehold()
        val en = assertNotNull(household.copy(language = Language.EN).familyShareSnapshot(0, now))
        assertTrue(en.text.contains("11 Jul 2026 23:00 – 12 Jul 2026 04:00"))
        assertTrue(en.text.contains("Times are in Tehran time (Asia/Tehran)."))

        val tr = assertNotNull(household.copy(language = Language.TR).familyShareSnapshot(0, now))
        assertTrue(tr.text.contains("Planlı elektrik kesintileri · Asia/Tehran"))
        assertTrue(tr.text.contains("• 11 Tem 2026 · 16:00 – 18:00"))
        assertTrue(tr.text.contains("• 11 Tem 2026 23:00 – 12 Tem 2026 04:00"))
        assertTrue(tr.text.contains("Saatler Tahran saatine (Asia/Tehran) göredir."))
        assertFalse(tr.text.contains("Scheduled power outages"))

        val faWords = Words(Language.FA)
        val fa = assertNotNull(household.copy(language = Language.FA).familyShareSnapshot(0, now))
        val faStart = faWords.date(day0)
        val faEnd = faWords.date(day1)
        assertTrue(fa.text.startsWith("خاموشی‌های برنامه‌ریزی‌شده · Asia/Tehran"))
        assertTrue(fa.text.contains("• $faStart · ۱۶:۰۰ تا ۱۸:۰۰"))
        assertTrue(fa.text.contains("• $faStart ۲۳:۰۰ تا $faEnd ۰۴:۰۰"))
        assertTrue(fa.text.contains("زمان‌ها به وقت تهران (Asia/Tehran) است."))
        assertFalse(fa.text.contains("11 Jul 2026"))
        assertEquals(3, Regex("^• ", RegexOption.MULTILINE).findAll(fa.text).count())

        val demo = household.copy(language = Language.FA, demo = true).familyShareSnapshot(0, now)
        assertNotNull(demo)
        assertTrue(demo.subject.contains(faWords.sample))
        assertTrue(demo.text.lineSequence().first().contains(faWords.sample))
        assertEquals(demo.subject, demo.text.lineSequence().first())
        for (language in Language.entries) {
            val normal =
                assertNotNull(household.copy(language = language).familyShareSnapshot(0, now))
            assertFalse(normal.text.contains(Words(language).sample))
            val marked =
                assertNotNull(
                    household.copy(language = language, demo = true).familyShareSnapshot(0, now),
                )
            assertTrue(marked.subject.contains(Words(language).sample))
            assertTrue(marked.text.contains(Words(language).sample))
        }
    }

    @Test
    fun excludesPrivateHomeAccountOutageAndProviderMetadata() {
        val household = sampleHousehold()
        val snapshot = assertNotNull(household.familyShareSnapshot(0, now))
        val rendered = snapshot.subject + "\n" + snapshot.text
        val secrets =
            listOf(
                "Private villa",
                "SECRET-TOKEN-123",
                "1234567890123",
                "private-active-id",
                "private-future-id",
                "private-overnight-a",
                "private-overnight-b",
                "private-ended-id",
                "private-old-id",
                "Other home",
                "OTHER-TOKEN-456",
                "9999999999999",
                "other-secret-id",
            )
        secrets.forEach { secret -> assertFalse(rendered.contains(secret), rendered) }
        assertFalse(rendered.contains("revision", ignoreCase = true))
        assertFalse(rendered.contains("checked", ignoreCase = true))
        assertFalse(rendered.contains("bill", ignoreCase = true))
        assertFalse(rendered.contains("token", ignoreCase = true))
        assertFalse(rendered.contains("account", ignoreCase = true))
    }

    @Test
    fun rejectsInvalidStaleOfflineAndEmptySelection() {
        val future = Outage("future-id", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val fresh = place(listOf(future))
        val household = state(listOf(fresh))
        assertNotNull(household.familyShareSnapshot(0, now))
        assertNull(household.familyShareSnapshot(-1, now))
        assertNull(household.familyShareSnapshot(1, now))
        assertNull(state(listOf(fresh), offline = true).familyShareSnapshot(0, now))
        assertNull(
            state(listOf(fresh.copy(issue = FetchIssue.PARTIAL))).familyShareSnapshot(0, now),
        )
        for (status in
            listOf(SyncStatus.STALE, SyncStatus.UNKNOWN, SyncStatus.EXPIRED, SyncStatus.REVOKED)) {
            assertNull(
                state(listOf(place(listOf(future), status = status))).familyShareSnapshot(0, now),
            )
        }
        assertNull(
            state(listOf(Place(feed = Feed(null, SyncStatus.FRESH)))).familyShareSnapshot(0, now),
        )
        assertNull(
            state(listOf(place(listOf(future), checkedAt = now - STALE_MS)))
                .familyShareSnapshot(0, now),
        )
        assertNotNull(
            state(listOf(place(listOf(future), checkedAt = now - STALE_MS + 1)))
                .familyShareSnapshot(0, now),
        )

        val until = startOfDay + 20 * hour
        val ending = Outage("until-window", until - hour, until)
        val atUntil = place(listOf(ending), checkedAt = until - hour, until = until)
        assertNotNull(state(listOf(atUntil)).familyShareSnapshot(0, until - 1))
        assertNull(state(listOf(atUntil)).familyShareSnapshot(0, until))

        assertNull(state(listOf(place(emptyList()))).familyShareSnapshot(0, now))
        assertNull(
            state(
                    listOf(
                        place(listOf(Outage("past", startOfDay + 8 * hour, startOfDay + 9 * hour))),
                    ),
                )
                .familyShareSnapshot(0, now),
        )
        assertNull(
            state(listOf(place(listOf(Outage("ended-now", startOfDay + 16 * hour, now)))))
                .familyShareSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(
                            listOf(Outage("bad", startOfDay + 18 * hour, startOfDay + 18 * hour)),
                        ),
                    ),
                )
                .familyShareSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(
                            listOf(future),
                            from = startOfDay + 19 * hour,
                            until = dayStart(day2),
                        ),
                    ),
                )
                .familyShareSnapshot(0, now),
        )
        val extreme = Outage("extreme", Long.MAX_VALUE - hour, Long.MAX_VALUE)
        val extremePlace =
            place(listOf(extreme), checkedAt = now, from = 0L, until = Long.MAX_VALUE)
        assertNull(state(listOf(extremePlace)).familyShareSnapshot(0, now))
    }

    @Test
    fun revalidationBlocksOutdatedOrUnavailableSelectionsBeforeSharing() {
        val household = sampleHousehold()
        val preview = assertNotNull(household.familyShareSnapshot(0, now))
        val unchanged = household.revalidateFamilyShare(preview, 0, now)
        assertIs<FamilyShareReview.Ready>(unchanged)
        assertEquals(preview, unchanged.snapshot)

        val changedPlace =
            place(
                listOf(
                    Outage("moved-id", startOfDay + 19 * hour, startOfDay + 20 * hour),
                    Outage("overnight-id", startOfDay + 23 * hour, nextDay + 4 * hour),
                ),
            )
        val changedState = state(listOf(changedPlace))
        val changed = changedState.revalidateFamilyShare(preview, 0, now)
        assertIs<FamilyShareReview.Changed>(changed)
        assertNotEquals(preview, changed.snapshot)
        assertTrue(changed.snapshot.text.contains("19:00 – 20:00"))
        assertFalse(changed.snapshot.text.contains("16:00 – 18:00"))
        // It still reflects current state; sharing the old preview would be wrong.
        assertIs<FamilyShareReview.Ready>(
            changedState.revalidateFamilyShare(changed.snapshot, 0, now),
        )

        // Time passing removes an ended active window, so confirmation must ask for review again.
        val later = (startOfDay + 18 * hour)
        val afterTime = household.revalidateFamilyShare(preview, 0, later)
        assertIs<FamilyShareReview.Changed>(afterTime)
        assertFalse(afterTime.snapshot.text.contains("16:00"))

        // A different selected place can never share a preview made for another place.
        assertIs<FamilyShareReview.Unavailable>(
            household.revalidateFamilyShare(preview, 1, now),
        )

        // Stale, offline, incomplete or ended selections become unavailable rather than ready.
        assertIs<FamilyShareReview.Unavailable>(
            household.copy(offline = true).revalidateFamilyShare(preview, 0, now),
        )
        assertIs<FamilyShareReview.Unavailable>(
            household
                .copy(places = listOf(household.places.first().copy(issue = FetchIssue.PARTIAL)))
                .revalidateFamilyShare(preview, 0, now),
        )
        assertIs<FamilyShareReview.Unavailable>(
            household.revalidateFamilyShare(preview, 0, startOfDay + 19 * hour),
        )
        val onlyFuture =
            state(
                listOf(
                    place(
                        listOf(Outage("future", startOfDay + 18 * hour, startOfDay + 19 * hour)),
                        checkedAt = now,
                    ),
                ),
            )
        val onlyFuturePreview = assertNotNull(onlyFuture.familyShareSnapshot(0, now))
        assertIs<FamilyShareReview.Unavailable>(
            onlyFuture.revalidateFamilyShare(
                onlyFuturePreview,
                0,
                startOfDay + 19 * hour + 30 * 60_000L,
            ),
        )

        // Language, demo flag and schedule text changes require re-review with the new preview.
        val translated = household.copy(language = Language.TR)
        val languageChanged = translated.revalidateFamilyShare(preview, 0, now)
        assertIs<FamilyShareReview.Changed>(languageChanged)
        assertTrue(languageChanged.snapshot.text.contains("Planlı elektrik kesintileri"))
        val demoChanged = household.copy(demo = true).revalidateFamilyShare(preview, 0, now)
        assertIs<FamilyShareReview.Changed>(demoChanged)
        assertTrue(demoChanged.snapshot.text.contains(Words(Language.EN).sample))
    }

    @Test
    fun confirmationReadsPersistedStateWhenCapturedUiStateIsUnchanged() = runTest {
        val uiState = sampleHousehold()
        val preview = assertNotNull(uiState.familyShareSnapshot(0, now))
        val persisted =
            state(
                listOf(
                    place(
                        listOf(
                            Outage("moved-id", startOfDay + 19 * hour, startOfDay + 20 * hour),
                            Outage("overnight-id", startOfDay + 23 * hour, nextDay + 4 * hour),
                        ),
                    ),
                    uiState.places[1],
                ),
            )
        val platform = FakePlatform()
        platform.persist(persisted)

        val review = confirmFamilyShare(platform, preview, 0, now)
        assertIs<FamilyShareReview.Changed>(review)
        assertEquals(1, platform.reads)
        assertTrue(review.snapshot.text.contains("19:00 – 20:00"))
        assertFalse(review.snapshot.text.contains("16:00 – 18:00"))
        assertFalse(review.snapshot.text.contains("Private villa"))
        assertFalse(review.snapshot.text.contains("SECRET-TOKEN-123"))

        // Re-confirming the refreshed preview against persisted state is ready without UI reload.
        val ready = confirmFamilyShare(platform, review.snapshot, 0, now)
        assertIs<FamilyShareReview.Ready>(ready)
        assertEquals(review.snapshot, ready.snapshot)
        assertEquals(2, platform.reads)
    }

    @Test
    fun confirmationRejectsReplacedHomeAtSameIndexEvenWithMatchingText() = runTest {
        val window = Outage("same-window", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val original =
            state(
                listOf(
                    place(
                        listOf(window),
                        name = "Private villa",
                        account = Account("SECRET-ONE", "1111111111111"),
                    ),
                ),
            )
        val replacement =
            state(
                listOf(
                    place(
                        listOf(window),
                        name = "Other home",
                        account = Account("SECRET-TWO", "2222222222222"),
                    ),
                ),
            )
        val preview = assertNotNull(original.familyShareSnapshot(0, now))
        val replacementPreview = assertNotNull(replacement.familyShareSnapshot(0, now))
        assertEquals(preview.subject, replacementPreview.subject)
        assertEquals(preview.text, replacementPreview.text)
        assertNotEquals(preview, replacementPreview)

        val platform = FakePlatform()
        platform.persist(replacement)
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(platform, preview, 0, now),
        )
        assertIs<FamilyShareReview.Unavailable>(
            replacement.revalidateFamilyShare(preview, 0, now),
        )
        assertIs<FamilyShareReview.Unavailable>(
            original.copy(places = emptyList()).revalidateFamilyShare(preview, 0, now),
        )
        val outbound = preview.subject + "\n" + preview.text
        assertFalse(outbound.contains("Private villa"))
        assertFalse(outbound.contains("SECRET-ONE"))
        assertFalse(outbound.contains("1111111111111"))
    }

    @Test
    fun confirmationFailsClosedOnReadFailureOrMissingSavedState() = runTest {
        val preview = assertNotNull(sampleHousehold().familyShareSnapshot(0, now))
        val failing = FakePlatform(failure = IllegalStateException("storage unavailable"))
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(failing, preview, 0, now),
        )
        assertEquals(1, failing.reads)
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(FakePlatform(stored = "{corrupt"), preview, 0, now),
        )
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(FakePlatform(stored = null), preview, 0, now),
        )
    }

    @Test
    fun confirmationFailsClosedAfterDisconnectOrRemovedHome() = runTest {
        val connected = sampleHousehold()
        val preview = assertNotNull(connected.familyShareSnapshot(0, now))
        val platform = FakePlatform()
        platform.persist(connected)
        assertIs<FamilyShareReview.Ready>(confirmFamilyShare(platform, preview, 0, now))

        platform.persist(connected.reset())
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(platform, preview, 0, now),
        )
        // Removing the selected home leaves another home at index 0; identity must differ.
        platform.persist(connected.copy(places = connected.places.drop(1)))
        assertIs<FamilyShareReview.Unavailable>(
            confirmFamilyShare(platform, preview, 0, now),
        )
        assertEquals(3, platform.reads)
    }
}
