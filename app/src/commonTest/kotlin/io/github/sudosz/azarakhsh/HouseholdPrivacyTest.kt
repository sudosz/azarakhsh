package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class HouseholdPrivacyTest {
    @Test
    fun localCopyNeverExposesCredentialsNamesOrIntegrationSecrets() {
        val place =
            Place(
                feed = Feed(),
                account = Account("SECRET-TOKEN-777", "9998887776665"),
                name = "Private villa",
                integrations =
                    IntegrationSettings(
                        telegramSandbox = true,
                        homeAssistantWebhook = true,
                        webhookUrl = "https://hooks.example.com/secret-path",
                        lastSandboxAt = 123L,
                        lastSandboxPayload = """{"private":true}""",
                    ),
            )
        val state = Household(language = Language.EN, places = listOf(place))
        val local = state.withoutCredentials()
        val stored = Json.encodeToString(local)

        val copied = local.places.single()
        assertNull(copied.account)
        assertNull(copied.billId)
        assertEquals("", copied.name)
        assertEquals(SyncStatus.EXPIRED, copied.feed.status)
        assertEquals(IntegrationSettings(), copied.integrations)
        for (secret in
            listOf(
                "SECRET-TOKEN-777",
                "9998887776665",
                "Private villa",
                "secret-path",
                "private",
            )) {
            assertFalse(secret in stored, stored)
        }
    }

    @Test
    fun localCopyKeepsLanguageOfflineAndDemoFlags() {
        val state =
            Household(
                language = Language.TR,
                offline = true,
                demo = false,
                notify = true,
                places =
                    listOf(
                        Place(feed = Feed(), manualSchedule = ManualSchedule(), useManual = true),
                    ),
            )
        val local = state.withoutCredentials()
        assertEquals(Language.TR, local.language)
        assertTrue(local.offline)
        assertFalse(local.demo)
        assertTrue(local.notify)
        assertTrue(local.places.single().useManual)
        assertNotNull(local.places.single().manualSchedule)
    }

    @Test
    fun sanitizedJsonScrubsSecretsButPreservesDemoFeeds() {
        val demo =
            Household(
                language = Language.EN,
                demo = true,
                places =
                    listOf(
                        Place(
                            feed =
                                Feed(Schedule(1, 0L, 0L, 60_000L, emptyList()), SyncStatus.FRESH),
                            account = Account("SECRET-TOKEN-777", "9998887776665"),
                            name = "Private villa",
                            integrations =
                                IntegrationSettings(
                                    webhookUrl = "https://hooks.example.com/secret",
                                ),
                        ),
                    ),
            )
        val sanitized = sanitizedHouseholdJson(Json.encodeToString(demo))
        for (secret in listOf("SECRET-TOKEN-777", "9998887776665", "secret")) {
            assertFalse(secret in sanitized, sanitized)
        }
        val loaded = Json.decodeFromString<Household>(sanitized)
        assertTrue(loaded.demo)
        // Demo freshness markers are display data and survive the sanitizing round trip.
        assertEquals(SyncStatus.FRESH, loaded.places.single().feed.status)
        assertNull(loaded.places.single().account)
        assertEquals("", loaded.places.single().name)
        assertEquals(IntegrationSettings(), loaded.places.single().integrations)
    }
}
