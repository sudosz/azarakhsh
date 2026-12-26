package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class TelegramTest {
    private val hour = 3_600_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day1 = LocalDate(2026, 7, 12)
    private val day2 = LocalDate(2026, 7, 13)
    private val startOfDay = dayStart(day0)
    private val nextDay = dayStart(day1)
    private val now = startOfDay + 17 * hour
    private val checked = startOfDay + 17 * hour
    private val botToken = "123456789:ABCdef_ghi-JKL"
    private val chatId = "-1001234567890"

    private class FakePlatform(
        var stored: String? = null,
        var failure: Exception? = null,
        var supported: Boolean = true,
    ) : Platform {
        var reads = 0

        override val telegramSendSupported: Boolean
            get() = supported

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

    private class FakeTransport(var result: TelegramSendResult = TelegramSendResult.SENT) :
        TelegramTransport {
        val calls = mutableListOf<Triple<String, String, String>>()
        var error: Exception? = null

        override suspend fun send(
            token: String,
            chatId: String,
            text: String,
        ): TelegramSendResult {
            calls += Triple(token, chatId, text)
            error?.let { throw it }
            return result
        }
    }

    private fun place(
        outages: List<Outage>,
        status: SyncStatus = SyncStatus.FRESH,
        name: String = "Private villa",
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed =
                Feed(
                    Schedule(1, checked, startOfDay, dayStart(day2), outages),
                    status,
                ),
            name = name,
            account = account,
        )

    private fun sampleHousehold(language: Language = Language.EN) =
        Household(
            language = language,
            places =
                listOf(
                    place(
                        listOf(
                            Outage(
                                "private-active-id",
                                startOfDay + 16 * hour,
                                startOfDay + 18 * hour,
                            ),
                            Outage(
                                "private-future-id",
                                startOfDay + 18 * hour,
                                startOfDay + 19 * hour,
                            ),
                            Outage(
                                "private-overnight-id",
                                startOfDay + 23 * hour,
                                nextDay + 4 * hour,
                            ),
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
    fun validationRejectsUnsafeTokenChatAndBlankTextWithoutRequests() = runTest {
        var requests = 0
        HttpClient(
                MockEngine {
                    requests++
                    respond("""{"ok":true}""", HttpStatusCode.OK)
                },
            ) {
                configureTelegramClient()
            }
            .use { client ->
                val transport = TelegramClient(client)
                val validToken = "123456:ABC_def-9"
                val validChat = "-1001234567890"
                assertTrue(validTelegramToken(validToken))
                assertTrue(validTelegramChatId(validChat))
                assertTrue(validTelegramChatId("12345"))

                val badTokens =
                    listOf(
                        "",
                        " ",
                        "123",
                        "abc:def",
                        "123:",
                        ":ABC",
                        "123:abc def",
                        "123:abc/def",
                        "123:abc?x=1",
                        "123:abc#frag",
                        "123:abc@evil",
                        "123:abc\n",
                        " 123:abc",
                        "۱۲۳:abc",
                        "1".repeat(21) + ":abc",
                        "123:" + "a".repeat(129),
                        "$validToken/../other",
                    )
                for (token in badTokens) {
                    assertFalse(validTelegramToken(token), token)
                    assertEquals(
                        TelegramSendResult.INVALID,
                        transport.send(token, validChat, "reviewed text"),
                    )
                }

                val badChats =
                    listOf(
                        "",
                        " ",
                        "0",
                        "-0",
                        "00",
                        "0123",
                        "-0123",
                        "+123",
                        "12 3",
                        "12.3",
                        "@channel",
                        "abc",
                        "۱۲۳",
                        "--1",
                        "1-2",
                        "123\n",
                        "9223372036854775808",
                    )
                for (chat in badChats) {
                    assertFalse(validTelegramChatId(chat), chat)
                    assertEquals(
                        TelegramSendResult.INVALID,
                        transport.send(validToken, chat, "reviewed text"),
                    )
                }

                assertEquals(
                    TelegramSendResult.INVALID,
                    transport.send(validToken, validChat, ""),
                )
                assertEquals(
                    TelegramSendResult.INVALID,
                    transport.send(validToken, validChat, "   \n"),
                )
            }
        assertEquals(0, requests)
    }

    @Test
    fun sendsExactReviewedSnapshotOnceToFixedTelegramHttpsEndpoint() = runTest {
        val snapshot = assertNotNull(sampleHousehold().familyShareSnapshot(0, now))
        var requests = 0
        var body = ""
        HttpClient(
                MockEngine { request ->
                    requests++
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("https", request.url.protocol.name)
                    assertEquals("api.telegram.org", request.url.host)
                    assertEquals("/bot$botToken/sendMessage", request.url.encodedPath)
                    assertTrue(request.url.parameters.isEmpty())
                    assertTrue(request.url.fragment.isEmpty())
                    assertEquals(
                        ContentType.Application.Json,
                        request.body.contentType?.withoutParameters(),
                    )
                    assertEquals("application/json", request.headers[HttpHeaders.Accept])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    body = request.body.toByteArray().decodeToString()
                    respond(
                        """{"ok":true,"result":{"message_id":7}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            ) {
                configureTelegramClient()
            }
            .use { client ->
                val result = TelegramClient(client).send(botToken, chatId, snapshot.text)
                assertEquals(TelegramSendResult.SENT, result)
            }
        assertEquals(1, requests)
        val json = assertIs<JsonObject>(Json.parseToJsonElement(body))
        assertEquals(setOf("chat_id", "text"), json.keys)
        assertEquals(chatId, (json["chat_id"] as JsonPrimitive).content)
        assertEquals(snapshot.text, (json["text"] as JsonPrimitive).content)

        // Only the reviewed times and generic footer leave the device.
        assertTrue(body.contains("18:00 – 19:00"))
        assertTrue(body.contains("23:00 – 12 Jul 2026 04:00"))
        val secrets =
            listOf(
                "Private villa",
                "SECRET-TOKEN-123",
                "1234567890123",
                "Other home",
                "OTHER-TOKEN-456",
                "9999999999999",
                "private-active-id",
                "private-future-id",
                "private-overnight-id",
                "other-secret-id",
                "saapa.ir",
                botToken,
            )
        secrets.forEach { secret -> assertFalse(body.contains(secret), body) }
    }

    @Test
    fun onlyHttpSuccessWithBooleanOkTrueIsConfirmed() = runTest {
        val cases =
            listOf(
                Triple(HttpStatusCode.OK, """{"ok":true}""", TelegramSendResult.SENT),
                Triple(
                    HttpStatusCode.OK,
                    """{"ok":false,"description":"raw detail"}""",
                    TelegramSendResult.FAILED,
                ),
                Triple(HttpStatusCode.OK, """{"ok":"true"}""", TelegramSendResult.FAILED),
                Triple(HttpStatusCode.OK, """{"ok":1}""", TelegramSendResult.FAILED),
                Triple(HttpStatusCode.OK, """{"ok":null}""", TelegramSendResult.FAILED),
                Triple(
                    HttpStatusCode.OK,
                    """{"result":{"message_id":1}}""",
                    TelegramSendResult.FAILED,
                ),
                Triple(HttpStatusCode.OK, """["ok",true]""", TelegramSendResult.FAILED),
                Triple(HttpStatusCode.OK, """{"ok":true} trailing""", TelegramSendResult.FAILED),
                Triple(HttpStatusCode.OK, "not-json", TelegramSendResult.FAILED),
                Triple(HttpStatusCode.OK, "", TelegramSendResult.FAILED),
                Triple(
                    HttpStatusCode.BadRequest,
                    """{"ok":true,"description":"raw"}""",
                    TelegramSendResult.FAILED,
                ),
                Triple(HttpStatusCode.Found, """{"ok":true}""", TelegramSendResult.FAILED),
                Triple(
                    HttpStatusCode.InternalServerError,
                    """{"ok":true}""",
                    TelegramSendResult.FAILED,
                ),
                Triple(
                    HttpStatusCode.TooManyRequests,
                    """{"ok":true}""",
                    TelegramSendResult.FAILED,
                ),
            )
        for ((status, responseBody, expected) in cases) {
            var requests = 0
            HttpClient(
                    MockEngine {
                        requests++
                        respond(responseBody, status)
                    },
                ) {
                    configureTelegramClient()
                }
                .use { client ->
                    val result = TelegramClient(client).send(botToken, chatId, "reviewed text")
                    assertEquals(expected, result, "$status $responseBody")
                    assertFalse(result.toString().contains("raw"), result.toString())
                }
            assertEquals(1, requests, "$status $responseBody")
        }
    }

    @Test
    fun transportErrorsAndTimeoutsAreGenericSingleAttemptFailures() = runTest {
        var failures = 0
        HttpClient(
                MockEngine {
                    failures++
                    throw IllegalStateException("raw failure $botToken $chatId")
                },
            ) {
                configureTelegramClient()
            }
            .use { client ->
                val result = TelegramClient(client).send(botToken, chatId, "reviewed text")
                assertEquals(TelegramSendResult.FAILED, result)
                assertFalse(result.toString().contains(botToken))
                assertFalse(result.toString().contains("raw"))
            }
        assertEquals(1, failures)

        var timeouts = 0
        HttpClient(
                MockEngine {
                    timeouts++
                    throw HttpRequestTimeoutException(it)
                },
            ) {
                configureTelegramClient()
            }
            .use { client ->
                assertEquals(
                    TelegramSendResult.FAILED,
                    TelegramClient(client).send(botToken, chatId, "reviewed text"),
                )
            }
        assertEquals(1, timeouts)
    }

    @Test
    fun redirectsAreNotFollowed() = runTest {
        val urls = mutableListOf<String>()
        HttpClient(
                MockEngine { request ->
                    urls += request.url.toString()
                    respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "https://evil.example/collect"),
                    )
                },
            ) {
                configureTelegramClient()
            }
            .use { client ->
                assertEquals(
                    TelegramSendResult.FAILED,
                    TelegramClient(client).send(botToken, chatId, "reviewed text"),
                )
            }
        assertEquals(1, urls.size)
        assertTrue(urls.single().startsWith("https://api.telegram.org/bot$botToken/"))
        assertFalse(urls.single().contains("evil.example"))
    }

    @Test
    fun sendsReviewedSnapshotOnlyAfterRereadingSavedConnectedState() = runTest {
        val household = sampleHousehold()
        val preview = assertNotNull(household.familyShareSnapshot(0, now))
        val platform = FakePlatform()
        platform.persist(household)
        val transport = FakeTransport(TelegramSendResult.SENT)

        val outcome = sendTelegramSnapshot(platform, transport, preview, 0, botToken, chatId, now)

        assertEquals(TelegramSendOutcome.Sent, outcome)
        assertEquals(1, platform.reads)
        assertEquals(1, transport.calls.size)
        val (token, chat, text) = transport.calls.single()
        assertEquals(botToken, token)
        assertEquals(chatId, chat)
        assertEquals(preview.text, text)
        assertFalse(text.contains("Private villa"))
        assertFalse(text.contains("SECRET-TOKEN-123"))
        assertFalse(text.contains("private-active-id"))
        assertFalse(text.contains(botToken))
        assertFalse(text.contains(chatId))
    }

    @Test
    fun changedPersistedScheduleRequiresFreshPreviewBeforeSending() = runTest {
        val uiState = sampleHousehold()
        val preview = assertNotNull(uiState.familyShareSnapshot(0, now))
        val moved =
            place(
                listOf(
                    Outage("moved-id", startOfDay + 19 * hour, startOfDay + 20 * hour),
                    Outage("overnight-id", startOfDay + 23 * hour, nextDay + 4 * hour),
                ),
            )
        val persisted = uiState.copy(places = listOf(moved, uiState.places[1]))
        val platform = FakePlatform()
        platform.persist(persisted)
        val transport = FakeTransport()

        val outcome = sendTelegramSnapshot(platform, transport, preview, 0, botToken, chatId, now)

        val changed = assertIs<TelegramSendOutcome.Changed>(outcome)
        assertEquals(1, platform.reads)
        assertEquals(0, transport.calls.size)
        assertTrue(changed.snapshot.text.contains("19:00 – 20:00"))
        assertFalse(changed.snapshot.text.contains("16:00 – 18:00"))
        assertFalse(changed.snapshot.text.contains("Private villa"))
        assertFalse(changed.snapshot.text.contains("SECRET-TOKEN-123"))

        val confirmed =
            sendTelegramSnapshot(platform, transport, changed.snapshot, 0, botToken, chatId, now)
        assertEquals(TelegramSendOutcome.Sent, confirmed)
        assertEquals(2, platform.reads)
        assertEquals(1, transport.calls.size)
        assertEquals(changed.snapshot.text, transport.calls.single().third)
    }

    @Test
    fun replacedHomeDemoOfflineDisconnectedAndUnsupportedFailClosed() = runTest {
        val window = Outage("same-window", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val original =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        place(
                            listOf(window),
                            name = "Private villa",
                            account = Account("SECRET-ONE", "1111111111111"),
                        ),
                    ),
            )
        val preview = assertNotNull(original.familyShareSnapshot(0, now))
        val transport = FakeTransport()

        // Same index and identical text, but a different saved home.
        val replacement =
            original.copy(
                places =
                    listOf(
                        place(
                            listOf(window),
                            name = "Other home",
                            account = Account("SECRET-TWO", "2222222222222"),
                        ),
                    ),
            )
        val replacedPlatform = FakePlatform()
        replacedPlatform.persist(replacement)
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(replacedPlatform, transport, preview, 0, botToken, chatId, now),
        )

        val demoPlatform = FakePlatform()
        demoPlatform.persist(original.copy(demo = true))
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(demoPlatform, transport, preview, 0, botToken, chatId, now),
        )

        val offlinePlatform = FakePlatform()
        offlinePlatform.persist(original.copy(offline = true))
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(offlinePlatform, transport, preview, 0, botToken, chatId, now),
        )

        // Same private bill identity, but the provider account was removed (disconnected).
        val disconnected =
            original.copy(
                places =
                    listOf(
                        original.places.single().copy(account = null, billId = "1111111111111"),
                    ),
            )
        assertIs<FamilyShareReview.Ready>(disconnected.revalidateFamilyShare(preview, 0, now))
        val disconnectedPlatform = FakePlatform()
        disconnectedPlatform.persist(disconnected)
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(
                disconnectedPlatform,
                transport,
                preview,
                0,
                botToken,
                chatId,
                now,
            ),
        )

        val removedPlatform = FakePlatform()
        removedPlatform.persist(original.copy(places = emptyList()))
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(removedPlatform, transport, preview, 0, botToken, chatId, now),
        )

        val previewPlatform = FakePlatform()
        previewPlatform.persist(original)
        val unsupported = FakePlatform(supported = false)
        unsupported.persist(original)
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(unsupported, transport, preview, 0, botToken, chatId, now),
        )
        assertEquals(0, unsupported.reads)
        assertEquals(0, transport.calls.size)
    }

    @Test
    fun invalidInputsUnreadableStateAndMissingStoreFailClosed() = runTest {
        val preview = assertNotNull(sampleHousehold().familyShareSnapshot(0, now))
        val transport = FakeTransport()

        val failing = FakePlatform(failure = IllegalStateException("raw $botToken"))
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(failing, transport, preview, 0, botToken, chatId, now),
        )
        assertEquals(1, failing.reads)

        val corrupt = FakePlatform(stored = "{corrupt $botToken $chatId")
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(corrupt, transport, preview, 0, botToken, chatId, now),
        )
        assertEquals(1, corrupt.reads)

        val missing = FakePlatform(stored = null)
        assertEquals(
            TelegramSendOutcome.Unavailable,
            sendTelegramSnapshot(missing, transport, preview, 0, botToken, chatId, now),
        )
        assertEquals(1, missing.reads)

        val ready = FakePlatform()
        ready.persist(sampleHousehold())
        for (badToken in listOf("", "bad", "1:abc/../x", "$botToken\n")) {
            assertEquals(
                TelegramSendOutcome.InvalidInput,
                sendTelegramSnapshot(ready, transport, preview, 0, badToken, chatId, now),
            )
        }
        for (badChat in listOf("", "0", "@channel", "12 3")) {
            assertEquals(
                TelegramSendOutcome.InvalidInput,
                sendTelegramSnapshot(ready, transport, preview, 0, botToken, badChat, now),
            )
        }
        assertEquals(0, ready.reads)
        assertEquals(0, transport.calls.size)
    }

    @Test
    fun transportFailureAndCancellationDoNotLeakRawErrors() = runTest {
        val preview = assertNotNull(sampleHousehold().familyShareSnapshot(0, now))
        val platform = FakePlatform()
        platform.persist(sampleHousehold())

        val failedTransport = FakeTransport(TelegramSendResult.FAILED)
        val failed =
            sendTelegramSnapshot(platform, failedTransport, preview, 0, botToken, chatId, now)
        assertEquals(TelegramSendOutcome.Failed, failed)
        assertFalse(failed.toString().contains(botToken))
        assertFalse(failed.toString().contains(chatId))

        val invalidTransport = FakeTransport(TelegramSendResult.INVALID)
        val invalid =
            sendTelegramSnapshot(platform, invalidTransport, preview, 0, botToken, chatId, now)
        assertEquals(TelegramSendOutcome.InvalidInput, invalid)
        assertFalse(invalid.toString().contains(botToken))

        val throwing =
            FakeTransport().apply { error = IllegalStateException("raw $botToken $chatId") }
        val thrown = sendTelegramSnapshot(platform, throwing, preview, 0, botToken, chatId, now)
        assertEquals(TelegramSendOutcome.Failed, thrown)
        assertFalse(thrown.toString().contains("raw"))
        assertFalse(thrown.toString().contains(botToken))
        assertFalse(thrown.toString().contains(chatId))

        val cancelling = FakeTransport().apply { error = CancellationException("cancelled") }
        val propagated =
            try {
                sendTelegramSnapshot(platform, cancelling, preview, 0, botToken, chatId, now)
                null
            } catch (cancelled: CancellationException) {
                cancelled
            }
        assertNotNull(propagated)
        assertEquals("cancelled", propagated.message)
    }

    @Test
    fun credentialsAndPrivateMetadataStayOutOfStateSerializationAndOutcomes() = runTest {
        val household = sampleHousehold()
        val saved = Json.encodeToString(household)
        assertFalse(saved.contains(botToken))
        assertFalse(saved.contains(chatId))
        assertFalse(saved.contains("botToken"))
        assertFalse(saved.contains("chatId"))

        val preview = assertNotNull(household.familyShareSnapshot(0, now))
        val platform = FakePlatform()
        platform.persist(household)
        val transport = FakeTransport(TelegramSendResult.SENT)
        val sent = sendTelegramSnapshot(platform, transport, preview, 0, botToken, chatId, now)
        assertEquals(TelegramSendOutcome.Sent, sent)

        val moved =
            place(
                listOf(
                    Outage("moved-id", startOfDay + 19 * hour, startOfDay + 20 * hour),
                    Outage("overnight-id", startOfDay + 23 * hour, nextDay + 4 * hour),
                ),
            )
        platform.persist(household.copy(places = listOf(moved, household.places[1])))
        val changed = sendTelegramSnapshot(platform, transport, preview, 0, botToken, chatId, now)
        assertIs<TelegramSendOutcome.Changed>(changed)

        val secrets =
            listOf(
                botToken,
                chatId,
                "Private villa",
                "SECRET-TOKEN-123",
                "1234567890123",
                "private-active-id",
                "private-future-id",
                "private-overnight-id",
                "moved-id",
                "overnight-id",
            )
        val outcomes =
            listOf(
                sent,
                changed,
                TelegramSendOutcome.Failed,
                TelegramSendOutcome.InvalidInput,
                TelegramSendOutcome.Unavailable,
            )
        for (outcome in outcomes) {
            val rendered = outcome.toString()
            secrets.forEach { secret -> assertFalse(rendered.contains(secret), rendered) }
        }
        for (secret in secrets.take(5)) {
            assertFalse(preview.toString().contains(secret), preview.toString())
        }
    }

    @Test
    fun draftPreservesVerbatimEditsAndInvalidInputNeverReachesTransport() = runTest {
        val household = sampleHousehold()
        val preview = assertNotNull(household.familyShareSnapshot(0, now))
        val platform = FakePlatform()
        platform.persist(household)
        val transport = FakeTransport(TelegramSendResult.SENT)
        val validToken = "123456:ABC_def-9"
        val validChat = "-1001234567890"

        var draft = TelegramDraft()
        assertFalse(draft.canSend)
        assertEquals(
            TelegramSendOutcome.InvalidInput,
            sendTelegramDraft(platform, transport, preview, 0, draft, now),
        )

        draft = draft.editToken(validToken).editChatId(validChat)
        assertTrue(draft.tokenValid)
        assertTrue(draft.chatIdValid)
        assertTrue(draft.canSend)

        // Pasted unsupported values stay verbatim; a previous valid ID is never retained.
        val badChats =
            listOf(
                "12x34",
                "\u22121001234567890",
                "\u20131001234567890",
                " -1001234567890\n",
                "-100 123",
                "0123",
                "-0",
                "abc",
                "",
                "1".repeat(21),
            )
        for (bad in badChats) {
            val edited = draft.editChatId(bad)
            assertEquals(bad, edited.chatId)
            assertFalse(edited.chatIdValid, bad)
            assertFalse(edited.canSend, bad)
            assertEquals(
                TelegramSendOutcome.InvalidInput,
                sendTelegramDraft(platform, transport, preview, 0, edited, now),
            )
        }
        val oversizedChat = draft.editChatId("1".repeat(21))
        assertEquals("1".repeat(21), oversizedChat.chatId)
        assertNotEquals(validChat, oversizedChat.chatId)
        assertFalse(oversizedChat.canSend)

        val badTokens =
            listOf(
                "123456:ABC def",
                "123456:ABC\n",
                " 123456:ABC",
                "123456:ABC/def",
                "\u06f2\u06f3:abc",
                "1".repeat(21) + ":abc",
                "123:" + "A".repeat(129),
                "",
            )
        for (bad in badTokens) {
            val edited = draft.editToken(bad)
            assertEquals(bad, edited.token)
            assertFalse(edited.tokenValid, bad)
            assertFalse(edited.canSend, bad)
            assertEquals(
                TelegramSendOutcome.InvalidInput,
                sendTelegramDraft(platform, transport, preview, 0, edited, now),
            )
        }
        val oversizedToken = draft.editToken("1".repeat(21) + ":abc")
        assertEquals("1".repeat(21) + ":abc", oversizedToken.token)
        assertFalse(oversizedToken.canSend)

        // No read or transport occurred for any rejected edit.
        assertEquals(0, platform.reads)
        assertEquals(0, transport.calls.size)

        // A valid verbatim draft sends exactly once with the exact token and signed ID.
        assertEquals(
            TelegramSendOutcome.Sent,
            sendTelegramDraft(platform, transport, preview, 0, draft, now),
        )
        assertEquals(1, platform.reads)
        assertEquals(1, transport.calls.size)
        val (sentToken, sentChat, sentText) = transport.calls.single()
        assertEquals(validToken, sentToken)
        assertEquals(validChat, sentChat)
        assertEquals(preview.text, sentText)

        // Credentials stay out of string representations.
        val rendered = draft.toString()
        assertFalse(rendered.contains(validToken))
        assertFalse(rendered.contains(validChat))
    }

    @Test
    fun recipientLabelIsolatesExactAsciiSignedIdForRtl() {
        val id = "-1001234567890"
        for (language in Language.entries) {
            val w = Words(language)
            val label = w.telegramRecipientLabel(id)
            assertTrue(label.contains("\u2066$id\u2069"), "$language: $label")
            assertFalse(label.contains("−"))
            assertTrue(label.indexOf('\u2066') < label.indexOf('\u2069'))
        }
        val fa = Words(Language.FA)
        val label = fa.telegramRecipientLabel(id)
        assertTrue(label.contains("\u2066-1001234567890\u2069"))
        assertFalse(label.contains(fa.num(id)))
    }

    @Test
    fun failureFeedbackSaysDeliveryIsUnconfirmedInsteadOfAutomaticRetry() {
        val en = Words(Language.EN).telegramFailed
        assertTrue(en.contains("unconfirmed", ignoreCase = true))
        assertFalse(en.contains("automatic", ignoreCase = true))
        assertFalse(en.contains("try again later", ignoreCase = true))
        val fa = Words(Language.FA).telegramFailed
        assertTrue(fa.contains("تأیید نشد"))
        assertFalse(fa.contains("بعداً"))
        val tr = Words(Language.TR).telegramFailed
        assertTrue(tr.contains("doğrulanamadı"))
        assertFalse(tr.contains("Daha sonra"))
    }

    @Test
    fun localizesTelegramControlsAndNoticesForAllLanguages() {
        val recipient = "-1001234567890"
        val strings = mutableMapOf<Language, List<String>>()
        for (language in Language.entries) {
            val w = Words(language)
            val values =
                listOf(
                    w.telegramAction,
                    w.telegramTitle,
                    w.telegramNote,
                    w.telegramToken,
                    w.telegramChatId,
                    w.telegramRecipient.replace("{0}", recipient),
                    w.telegramRecipientLabel(recipient),
                    w.telegramPreview,
                    w.telegramSend,
                    w.telegramInvalid,
                    w.telegramChanged,
                    w.telegramSent,
                    w.telegramFailed,
                    w.telegramUnavailable,
                )
            values.forEach { assertTrue(it.isNotBlank(), "$language: $it") }
            assertTrue(
                w.telegramRecipient.replace("{0}", recipient).contains(recipient),
                "$language",
            )
            strings[language] = values
        }
        assertTrue(Words(Language.EN).telegramNote.contains("never saved"))
        assertTrue(Words(Language.FA).telegramNote.contains("ذخیره نمی‌شود"))
        assertTrue(Words(Language.TR).telegramNote.contains("hiç kaydedilmez"))
        assertEquals("Send to Telegram", Words(Language.EN).telegramSend)
        assertEquals("Telegram'a gönder", Words(Language.TR).telegramSend)
        assertNotEquals(strings.getValue(Language.EN), strings.getValue(Language.FA))
        assertNotEquals(strings.getValue(Language.EN), strings.getValue(Language.TR))
        assertNotEquals(strings.getValue(Language.FA), strings.getValue(Language.TR))
    }
}
