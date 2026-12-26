package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class IntegrationEventsTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day = dayStart(day0)
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val alertAt = day + 17 * hour + 30 * minute
    private val start = day + 18 * hour
    private val end = day + 19 * hour
    private val bill = "1234567890123"
    private val secret = "AbCdEfGh_1234-5678"
    private val validUrl = "https://ha.example.com:8123/api/webhook/$secret"
    private val outage = Outage("private-outage-id", start, end)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))

    private class FakePlatform(
        var stored: String? = null,
        var failRead: Exception? = null,
        var failSave: Exception? = null,
        var notificationsEnabled: Boolean = true,
    ) : Platform {
        var reads = 0
        var saves = 0

        override val canConnect = true

        override fun read(): String? {
            reads++
            failRead?.let { throw it }
            return stored
        }

        override fun save(value: String) {
            saves++
            failSave?.let { throw it }
            stored = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = notificationsEnabled

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit

        fun persist(state: Household) {
            stored = Json.encodeToString(state)
        }

        fun loaded(): Household = Json.decodeFromString(checkNotNull(stored))
    }

    private class FakeWebhook(var result: WebhookSendResult = WebhookSendResult.SENT) :
        WebhookTransport {
        val urls = mutableListOf<String>()
        var error: Throwable? = null

        override suspend fun send(url: String): WebhookSendResult {
            urls += url
            error?.let { throw it }
            return result
        }
    }

    private fun place(
        integrations: IntegrationSettings = IntegrationSettings(),
        offsets: Set<Int> = setOf(30),
        account: Account? = Account("SECRET-TOKEN", bill),
        feed: Feed = Feed(schedule, SyncStatus.FRESH),
        issue: FetchIssue? = null,
        remindAtEnd: Boolean = false,
        eveningBriefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        name: String = "Private villa",
    ) =
        Place(
            feed = feed,
            offsets = offsets,
            account = account,
            name = name,
            issue = issue,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
            integrations = integrations,
        )

    private fun household(
        place: Place =
            place(
                integrations =
                    IntegrationSettings(
                        telegramSandbox = true,
                        homeAssistantWebhook = true,
                        webhookUrl = validUrl,
                    ),
            ),
        places: List<Place> = listOf(place),
        notify: Boolean = true,
        offline: Boolean = false,
        demo: Boolean = false,
    ) =
        Household(
            language = Language.EN,
            places = places,
            notify = notify,
            offline = offline,
            demo = demo,
        )

    private fun startAlert(state: Household, index: Int = 0, at: Long = alertAt): Alert =
        state.alerts(at).single { it.id.startsWith("$index-") && it.at == at }

    @Test
    fun settingsDefaultDisabledRedactSecretsAndPersistAcrossLegacyDecode() {
        val defaults = IntegrationSettings()
        assertFalse(defaults.telegramSandbox)
        assertFalse(defaults.homeAssistantWebhook)
        assertEquals("", defaults.webhookUrl)
        assertNull(defaults.lastSandboxAt)
        assertNull(defaults.lastSandboxPayload)
        assertFalse(defaults.anyEnabled)
        assertFalse(Place(Feed()).integrations.anyEnabled)

        val legacy =
            Json.decodeFromString<Household>("""{"language":"FA","places":[{"feed":{}}]}""")
        assertEquals(defaults, legacy.places.single().integrations)

        val populated =
            IntegrationSettings(
                telegramSandbox = true,
                homeAssistantWebhook = true,
                webhookUrl = validUrl,
                lastSandboxAt = alertAt,
                lastSandboxPayload = """{"chat_id":"sandbox","text":"sample"}""",
            )
        val rendered = populated.toString()
        assertFalse(rendered.contains(secret))
        assertFalse(rendered.contains("ha.example.com"))
        assertFalse(rendered.contains(validUrl))
        assertFalse(rendered.contains("sample"))
        assertTrue(rendered.contains("webhookConfigured=true"))
        assertTrue(rendered.contains("webhookValid=true"))
        assertTrue(rendered.contains("hasLastSandbox=true"))

        val roundTrip = Json.decodeFromString<IntegrationSettings>(Json.encodeToString(populated))
        assertEquals(populated, roundTrip)
    }

    @Test
    fun stateMutatorsEnforceConnectedOptInAndResetWebhookOnUrlChange() {
        val initial = household(place = place(integrations = IntegrationSettings()))
        assertSame(initial, initial.withHomeAssistantWebhook(0, true))
        assertSame(initial, initial.withWebhookUrl(0, "http://ha.example.com/api/webhook/$secret"))
        assertSame(initial, initial.withWebhookUrl(0, "https://localhost/api/webhook/$secret"))
        assertSame(initial, initial.withWebhookUrl(0, "bad-url"))

        val withUrl = initial.withWebhookUrl(0, validUrl)
        assertEquals(validUrl, withUrl.places[0].integrations.webhookUrl)
        assertFalse(withUrl.places[0].integrations.homeAssistantWebhook)

        val armed = withUrl.withHomeAssistantWebhook(0, true).withTelegramSandbox(0, true)
        assertTrue(armed.places[0].integrations.homeAssistantWebhook)
        assertTrue(armed.places[0].integrations.telegramSandbox)

        val changedUrl = armed.withWebhookUrl(0, "https://other.example.com/api/webhook/$secret")
        assertEquals(
            "https://other.example.com/api/webhook/$secret",
            changedUrl.places[0].integrations.webhookUrl,
        )
        assertFalse(changedUrl.places[0].integrations.homeAssistantWebhook)
        assertTrue(changedUrl.places[0].integrations.telegramSandbox)

        val cleared = armed.withWebhookUrl(0, "")
        assertEquals("", cleared.places[0].integrations.webhookUrl)
        assertFalse(cleared.places[0].integrations.homeAssistantWebhook)

        assertSame(initial, initial.copy(demo = true).withTelegramSandbox(0, true))
        assertSame(initial, initial.copy(offline = true).withTelegramSandbox(0, true))
        assertSame(
            initial,
            initial.copy(places = listOf(place(account = null))).withTelegramSandbox(0, true),
        )
        assertSame(withUrl, withUrl.copy(demo = true).withHomeAssistantWebhook(0, true))
        assertSame(withUrl, withUrl.copy(offline = true).withHomeAssistantWebhook(0, true))
        assertSame(
            withUrl,
            withUrl
                .copy(places = listOf(withUrl.places[0].copy(account = null)))
                .withHomeAssistantWebhook(0, true),
        )
        assertFalse(
            armed
                .copy(demo = true)
                .withTelegramSandbox(0, false)
                .places[0]
                .integrations
                .telegramSandbox,
        )
        assertFalse(
            armed
                .copy(offline = true)
                .withHomeAssistantWebhook(0, false)
                .places[0]
                .integrations
                .homeAssistantWebhook,
        )
        assertSame(armed, armed.withLastTelegramSandbox(0, alertAt, "x".repeat(600)))
        val withSandbox =
            armed.withLastTelegramSandbox(0, alertAt, """{"chat_id":"sandbox","text":"ok"}""")
        assertEquals(alertAt, withSandbox.places[0].integrations.lastSandboxAt)
        val wiped = withSandbox.clearTelegramSandbox(0)
        assertNull(wiped.places[0].integrations.lastSandboxAt)
        assertNull(wiped.places[0].integrations.lastSandboxPayload)
    }

    @Test
    fun webhookUrlValidationAllowsSafeHttpsAndRejectsUnsafeInputs() {
        val valid =
            listOf(
                validUrl,
                "https://hooks.ui.nabu.casa/api/webhook/12345678",
                "https://homeassistant.local/api/webhook/my-secret_99",
                "https://192.168.1.50:8123/api/webhook/abcdefgh",
                "https://[2001:db8::1]:8123/api/webhook/abcdefgh",
                "https://[fd00::1]/api/webhook/abcdefgh",
            )
        valid.forEach { assertTrue(validHomeAssistantWebhookUrl(it), it) }

        val invalid =
            listOf(
                "",
                " ",
                "http://ha.example.com/api/webhook/$secret",
                "HTTPS://ha.example.com/api/webhook/$secret",
                "https://ha.example.com/api/webhook/short7",
                "https://ha.example.com/api/webhook/",
                "https://ha.example.com/api/webhook/$secret/",
                "https://ha.example.com/api/webhook/$secret/extra",
                "https://ha.example.com/api/webhook/$secret?x=1",
                "https://ha.example.com/api/webhook/$secret#frag",
                "https://ha.example.com/api/webhook/..%2fadmin123",
                "https://ha.example.com/api/webhook/" + "a".repeat(129),
                "https://ha.example.com/api/other/$secret",
                "https://ha.example.com//api/webhook/$secret",
                "https://user:pass@ha.example.com/api/webhook/$secret",
                "https://localhost/api/webhook/$secret",
                "https://sub.localhost/api/webhook/$secret",
                "https://127.0.0.1/api/webhook/$secret",
                "https://127.1/api/webhook/$secret",
                "https://0177.0.0.1/api/webhook/$secret",
                "https://2130706433/api/webhook/$secret",
                "https://0.0.0.0/api/webhook/$secret",
                "https://169.254.169.254/api/webhook/$secret",
                "https://[::1]/api/webhook/$secret",
                "https://[::]/api/webhook/$secret",
                "https://[0:0:0:0:0:0:0:1]/api/webhook/$secret",
                "https://[::ffff:127.0.0.1]/api/webhook/$secret",
                "https://[::ffff:7f00:1]/api/webhook/$secret",
                "https://[fe80::1]/api/webhook/$secret",
                "https://ha.example.com:0/api/webhook/$secret",
                "https://ha.example.com:65536/api/webhook/$secret",
                "https://ha.example.com:08123/api/webhook/$secret",
                " $validUrl",
                "$validUrl\n",
                "https://ha.example.com/api/webhook/abcd\\efgh",
                "https://ha.example.com/api/webhook/۱۲۳۴۵۶۷۸",
            )
        invalid.forEach { assertFalse(validHomeAssistantWebhookUrl(it), it) }
    }

    @Test
    fun webhookClientPostsGenericEventWithoutRedirectsOrRetries() = runTest {
        var requests = 0
        var body = ""
        HttpClient(
                MockEngine { request ->
                    requests++
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(validUrl, request.url.toString())
                    assertEquals(
                        ContentType.Application.Json,
                        request.body.contentType?.withoutParameters(),
                    )
                    assertNull(request.headers[HttpHeaders.Authorization])
                    body = request.body.toByteArray().decodeToString()
                    respond("", HttpStatusCode.OK)
                },
            ) {
                configureWebhookClient()
            }
            .use { client ->
                assertEquals(
                    WebhookSendResult.SENT,
                    HomeAssistantWebhookClient(client).send(validUrl),
                )
            }
        assertEquals(1, requests)
        assertEquals(PLANNED_REMINDER_PAYLOAD, body)
        val json = assertIs<JsonObject>(Json.parseToJsonElement(body))
        assertEquals(setOf("event"), json.keys)
        assertEquals(INTEGRATION_EVENT_TYPE, (json["event"] as JsonPrimitive).content)
        assertFalse(body.contains(secret))
        assertFalse(body.contains(bill))

        val statusCases =
            listOf(
                HttpStatusCode.OK to WebhookSendResult.SENT,
                HttpStatusCode.NoContent to WebhookSendResult.SENT,
                HttpStatusCode.Found to WebhookSendResult.FAILED,
                HttpStatusCode.BadRequest to WebhookSendResult.FAILED,
                HttpStatusCode.InternalServerError to WebhookSendResult.FAILED,
                HttpStatusCode.TooManyRequests to WebhookSendResult.FAILED,
            )
        for ((status, expected) in statusCases) {
            var calls = 0
            HttpClient(
                    MockEngine {
                        calls++
                        respond(
                            "secret-response",
                            status,
                            headersOf(HttpHeaders.Location, "https://evil.example/collect"),
                        )
                    },
                ) {
                    configureWebhookClient()
                }
                .use { client ->
                    assertEquals(expected, HomeAssistantWebhookClient(client).send(validUrl))
                }
            assertEquals(1, calls, status.toString())
        }

        var invalidCalls = 0
        HttpClient(
                MockEngine {
                    invalidCalls++
                    respond("", HttpStatusCode.OK)
                },
            ) {
                configureWebhookClient()
            }
            .use { client ->
                assertEquals(
                    WebhookSendResult.INVALID,
                    HomeAssistantWebhookClient(client).send("http://bad/api/webhook/$secret"),
                )
            }
        assertEquals(0, invalidCalls)

        var timeoutCalls = 0
        HttpClient(
                MockEngine {
                    timeoutCalls++
                    throw HttpRequestTimeoutException(it)
                },
            ) {
                configureWebhookClient()
            }
            .use { client ->
                assertEquals(
                    WebhookSendResult.FAILED,
                    HomeAssistantWebhookClient(client).send(validUrl),
                )
            }
        assertEquals(1, timeoutCalls)
    }

    @Test
    fun eligibilityEnforcesOptInChannelFreshnessQuietPauseDelayAndDuplicates() {
        val state = household()
        val alert = startAlert(state)
        assertNotNull(state.eligibleIntegrationReminder(alert, alertAt))
        assertNotNull(
            state.eligibleIntegrationReminder(alert, alertAt + INTEGRATION_MAX_LATENESS_MS - 1),
        )
        assertNull(state.eligibleIntegrationReminder(alert, alertAt - 1))
        assertNull(state.eligibleIntegrationReminder(alert, alertAt + INTEGRATION_MAX_LATENESS_MS))
        assertNull(state.eligibleIntegrationReminder(alert, start))
        assertNull(state.eligibleIntegrationReminder(alert, alertAt, posted = false))
        assertNull(state.eligibleIntegrationReminder(alert, alertAt, TaskerPostSource.SNOOZE))
        assertNull(state.eligibleIntegrationReminder(alert, alertAt, TaskerPostSource.TEST))
        assertNull(
            state.eligibleIntegrationReminder(
                alert,
                alertAt,
                channelStatus = TaskerChannelStatus.DENIED,
            ),
        )
        assertNull(
            state.eligibleIntegrationReminder(
                alert,
                alertAt,
                channelStatus = TaskerChannelStatus.UNKNOWN,
            ),
        )

        val blocked =
            listOf(
                state.withTelegramSandbox(0, false).withHomeAssistantWebhook(0, false),
                state.copy(notify = false),
                state.copy(offline = true),
                state.copy(demo = true),
                state.copy(places = listOf(state.places[0].copy(account = null))),
                state.copy(
                    places =
                        listOf(
                            state.places[0].copy(feed = Feed(schedule, SyncStatus.STALE)),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            state.places[0].copy(issue = FetchIssue.NETWORK),
                        ),
                ),
                state.withQuietHours(0, 17 * 60, 18 * 60),
                state.withPausedUntil(0, alertAt + 1),
            )
        blocked.forEach { target ->
            assertNull(target.eligibleIntegrationReminder(alert, alertAt))
        }

        // Duplicate outage windows collapse to the canonical lexicographically first ID.
        val dupA = Outage("dup-a", start, end)
        val dupB = Outage("dup-b", start, end)
        val dupState =
            household(
                place =
                    place(
                        integrations = IntegrationSettings(telegramSandbox = true),
                        feed = Feed(schedule.copy(outages = listOf(dupB, dupA)), SyncStatus.FRESH),
                    ),
            )
        val dupAlerts =
            dupState.alerts(alertAt).filter { it.at == alertAt && it.id.startsWith("0-") }
        val allowed = dupAlerts.mapNotNull { dupState.eligibleIntegrationReminder(it, alertAt) }
        assertEquals(1, allowed.size)
        assertEquals("dup-a", allowed.single().reminder.outage.id)

        // End reminders, briefing alerts and zero-offset reminders are excluded.
        val zeroState =
            household(
                place =
                    place(
                        offsets = setOf(0),
                        integrations = IntegrationSettings(telegramSandbox = true),
                    ),
            )
        val zeroAlert = startAlert(zeroState, at = start)
        assertNull(zeroState.eligibleIntegrationReminder(zeroAlert, start))
    }

    @Test
    fun dispatchRevalidatesRecordsLocalSandboxAndHandlesWebhookFailuresAndCancellation() = runTest {
        val state = household()
        val alert = startAlert(state)
        val binding =
            IntegrationBinding(bill, 1, allowSandbox = true, expectedWebhookUrl = validUrl)
        assertFalse(binding.toString().contains(bill))
        assertFalse(binding.toString().contains(secret))
        assertFalse(binding.toString().contains(validUrl))
        val platform = FakePlatform()
        platform.persist(state)
        val webhook = FakeWebhook(WebhookSendResult.SENT)

        val outcome =
            dispatchIntegrationReminder(
                platform = platform,
                webhookTransport = webhook,
                alert = alert,
                now = alertAt + 10_000L,
                binding = binding,
            )
        assertTrue(outcome.sandboxRecorded)
        assertEquals(WebhookSendResult.SENT, outcome.webhookResult)
        assertEquals(listOf(validUrl), webhook.urls)

        val saved = platform.loaded().places.single().integrations
        assertEquals(alertAt + 10_000L, saved.lastSandboxAt)
        val payload = assertNotNull(saved.lastSandboxPayload)
        val json = assertIs<JsonObject>(Json.parseToJsonElement(payload))
        assertEquals(setOf("chat_id", "text"), json.keys)
        assertEquals(TELEGRAM_SANDBOX_CHAT_ID, (json["chat_id"] as JsonPrimitive).content)
        val text = (json["text"] as JsonPrimitive).content
        assertTrue(text.contains("30 min before"))
        assertTrue(text.contains("18:00"))
        assertTrue(text.contains("not sent to Telegram"))
        assertFalse(payload.contains("Private villa"))
        assertFalse(payload.contains("SECRET-TOKEN"))
        assertFalse(payload.contains(bill))
        assertFalse(payload.contains("private-outage-id"))
        assertFalse(payload.contains(secret))

        // Delayed past 5 minutes, changed place count, or revoked notification permission drop
        // both.
        val webhookBlocked = FakeWebhook()
        val delayed =
            dispatchIntegrationReminder(
                platform = platform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt + INTEGRATION_MAX_LATENESS_MS,
                binding = binding,
            )
        assertFalse(delayed.sandboxRecorded)
        assertNull(delayed.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val shifted =
            dispatchIntegrationReminder(
                platform = platform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding.copy(placeCount = 2),
            )
        assertFalse(shifted.sandboxRecorded)
        assertNull(shifted.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val revoked = FakePlatform(notificationsEnabled = false).apply { persist(state) }
        val revokedOutcome =
            dispatchIntegrationReminder(
                platform = revoked,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding,
            )
        assertFalse(revokedOutcome.sandboxRecorded)
        assertNull(revokedOutcome.webhookResult)
        assertEquals(0, revoked.reads)
        assertEquals(0, revoked.saves)
        assertEquals(0, webhookBlocked.urls.size)

        // Replaced bill ID (same index/count), changed URL, and newly enabled routes are rejected.
        val wrongBill =
            dispatchIntegrationReminder(
                platform = platform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding.copy(billId = "9999999999999"),
            )
        assertFalse(wrongBill.sandboxRecorded)
        assertNull(wrongBill.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val otherUrl = "https://other.example.com/api/webhook/$secret"
        val changedUrlState = state.withWebhookUrl(0, otherUrl).withHomeAssistantWebhook(0, true)
        val changedUrlPlatform = FakePlatform().apply { persist(changedUrlState) }
        val changedUrlOutcome =
            dispatchIntegrationReminder(
                platform = changedUrlPlatform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding,
            )
        assertTrue(changedUrlOutcome.sandboxRecorded)
        assertNull(changedUrlOutcome.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val sandboxOnlyBinding = binding.copy(expectedWebhookUrl = null)
        val newlyEnabledWebhook =
            dispatchIntegrationReminder(
                platform = platform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = sandboxOnlyBinding,
            )
        assertTrue(newlyEnabledWebhook.sandboxRecorded)
        assertNull(newlyEnabledWebhook.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val webhookOnlyBinding = binding.copy(allowSandbox = false)
        val webhookOnlyPlatform = FakePlatform().apply { persist(state) }
        val webhookOnlySent = FakeWebhook(WebhookSendResult.SENT)
        val newlyEnabledSandbox =
            dispatchIntegrationReminder(
                platform = webhookOnlyPlatform,
                webhookTransport = webhookOnlySent,
                alert = alert,
                now = alertAt,
                binding = webhookOnlyBinding,
            )
        assertFalse(newlyEnabledSandbox.sandboxRecorded)
        assertEquals(0, webhookOnlyPlatform.saves)
        assertEquals(listOf(validUrl), webhookOnlySent.urls)

        // Concurrent edit during sandbox save prevents overwriting and triggers webhook recheck.
        val concurrentPlatform = FakePlatform().apply { persist(state) }
        val concurrentWebhook = FakeWebhook(WebhookSendResult.SENT)
        var capturedExpected: Household? = null
        var capturedUpdated: Household? = null
        val concurrentOutcome =
            dispatchIntegrationReminder(
                platform = concurrentPlatform,
                webhookTransport = concurrentWebhook,
                alert = alert,
                now = alertAt,
                binding = binding,
                saveSandbox = { expected, updated ->
                    capturedExpected = expected
                    capturedUpdated = updated
                    concurrentPlatform.persist(expected.withHomeAssistantWebhook(0, false))
                    false
                },
            )
        assertFalse(concurrentOutcome.sandboxRecorded)
        assertNull(concurrentOutcome.webhookResult)
        assertEquals(state, capturedExpected)
        assertNotNull(capturedUpdated?.places?.single()?.integrations?.lastSandboxPayload)
        assertFalse(concurrentPlatform.loaded().places.single().integrations.homeAssistantWebhook)
        assertEquals(0, concurrentWebhook.urls.size)

        // Post-sandbox permission revocation or URL swap stops the webhook even if sandbox saved.
        val postPermPlatform = FakePlatform().apply { persist(state) }
        val postPermOutcome =
            dispatchIntegrationReminder(
                platform = postPermPlatform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding,
                saveSandbox = { _, updated ->
                    postPermPlatform.persist(updated)
                    postPermPlatform.notificationsEnabled = false
                    true
                },
            )
        assertTrue(postPermOutcome.sandboxRecorded)
        assertNull(postPermOutcome.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        val postUrlPlatform = FakePlatform().apply { persist(state) }
        val postUrlOutcome =
            dispatchIntegrationReminder(
                platform = postUrlPlatform,
                webhookTransport = webhookBlocked,
                alert = alert,
                now = alertAt,
                binding = binding,
                saveSandbox = { _, updated ->
                    postUrlPlatform.persist(
                        updated.withWebhookUrl(0, otherUrl).withHomeAssistantWebhook(0, true),
                    )
                    true
                },
            )
        assertTrue(postUrlOutcome.sandboxRecorded)
        assertNull(postUrlOutcome.webhookResult)
        assertEquals(0, webhookBlocked.urls.size)

        // Sandbox-only mode never invokes webhook transport.
        val sandboxOnly = FakePlatform()
        sandboxOnly.persist(
            household(place = place(integrations = IntegrationSettings(telegramSandbox = true))),
        )
        val throwingUnused =
            FakeWebhook().apply { error = AssertionError("transport must not be called") }
        val sandboxOutcome =
            dispatchIntegrationReminder(
                sandboxOnly,
                throwingUnused,
                alert,
                alertAt,
                binding =
                    IntegrationBinding(bill, 1, allowSandbox = true, expectedWebhookUrl = null),
            )
        assertTrue(sandboxOutcome.sandboxRecorded)
        assertNull(sandboxOutcome.webhookResult)
        assertEquals(0, throwingUnused.urls.size)

        // Throwing webhook fails cleanly without leaking secrets; cancellation propagates.
        val throwing = FakeWebhook().apply { error = IllegalStateException("raw $secret") }
        val thrownOutcome =
            dispatchIntegrationReminder(platform, throwing, alert, alertAt, binding = binding)
        assertEquals(WebhookSendResult.FAILED, thrownOutcome.webhookResult)
        assertFalse(thrownOutcome.toString().contains(secret))

        val cancelling = FakeWebhook().apply { error = CancellationException("cancelled") }
        val propagated =
            try {
                dispatchIntegrationReminder(
                    platform,
                    cancelling,
                    alert,
                    alertAt,
                    binding = binding,
                )
                null
            } catch (cancelled: CancellationException) {
                cancelled
            }
        assertNotNull(propagated)
        assertEquals("cancelled", propagated.message)
    }

    @Test
    fun localizedCopyIsPresentDistinctAndHonestAcrossLanguages() {
        val groups =
            listOf(
                Language.entries.map { Words(it).integrationTitle },
                Language.entries.map { Words(it).integrationGenericTitle },
                Language.entries.map { Words(it).integrationSandboxTitle },
                Language.entries.map { Words(it).integrationSandboxNote },
                Language.entries.map { Words(it).integrationSandboxTag },
                Language.entries.map { Words(it).integrationSandboxEmpty },
                Language.entries.map { Words(it).integrationSandboxLast },
                Language.entries.map { Words(it).integrationSandboxClear },
                Language.entries.map { Words(it).integrationWebhookTitle },
                Language.entries.map { Words(it).integrationWebhookNote },
                Language.entries.map { Words(it).integrationWebhookUrlLabel },
                Language.entries.map { Words(it).integrationWebhookInvalid },
                Language.entries.map { Words(it).integrationWebhookUnsaved },
                Language.entries.map { Words(it).integrationSaveUrl },
            )
        groups.forEach { values ->
            values.forEach { assertTrue(it.isNotBlank()) }
            assertEquals(3, values.toSet().size)
        }
        val en = Words(Language.EN)
        assertTrue(en.integrationSandboxNote.contains("local simulation"))
        assertTrue(en.integrationSandboxNote.contains("sends nothing"))
        assertTrue(en.integrationWebhookNote.contains(INTEGRATION_EVENT_TYPE))
        assertTrue(en.integrationWebhookNote.contains("mqtt.publish"))
        assertTrue(en.integrationWebhookNote.contains("No redirects, retries or live test"))
        assertTrue(Words(Language.FA).integrationWebhookNote.contains("mqtt.publish"))
        assertTrue(Words(Language.TR).integrationWebhookNote.contains("mqtt.publish"))
    }
}
