package io.github.sudosz.azarakhsh

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.prefs.Preferences
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Regression coverage for the versioned desktop state file: long payloads beyond the Preferences
 * 8192-character limit, validated and scrubbed legacy migration, no stale fallback on a corrupt
 * file, and atomic replacement that preserves the previous file when a write fails. All Preferences
 * access uses a synthetic test node that is removed after each test.
 */
class DesktopStateStoreTest {
    private fun withStore(
        legacy: Preferences,
        directory: Path,
        block: (DesktopStateStore) -> Unit,
    ) {
        block(DesktopStateStore(legacy, directory))
    }

    @Test
    fun payloadLongerThanThePreferencesLimitSurvivesARoundTrip() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            val payload = "x".repeat(200_000)
            withStore(legacy, directory) {
                it.write(payload)
                assertEquals(payload, it.read())
            }
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun absentFileMigratesLegacyPreferencesAndRemovesThemOnlyAfterWriting() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            val payload = Json.encodeToString(Household(language = Language.TR))
            legacy.put(LEGACY_HOME_KEY, payload)
            withStore(legacy, directory) {
                assertEquals(payload, it.read())
                assertNull(legacy.get(LEGACY_HOME_KEY, null))
                assertTrue(Files.exists(directory.resolve("state-v1.json")))
                assertEquals(payload, it.read())
            }
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun migrationScrubsFakeSecretsFromALegacyPayload() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            val place =
                Place(
                    feed = Feed(),
                    account = Account("SECRET-TOKEN-777", "9998887776665"),
                    name = "Private villa",
                    integrations =
                        IntegrationSettings(
                            homeAssistantWebhook = true,
                            webhookUrl = "https://hooks.example.com/secret-path",
                            lastSandboxPayload = """{"private":true}""",
                        ),
                )
            val legacyValue =
                Json.encodeToString(Household(language = Language.EN, places = listOf(place)))
            legacy.put(LEGACY_HOME_KEY, legacyValue)
            val migrated = assertNotNull(DesktopStateStore(legacy, directory).read())
            assertNull(legacy.get(LEGACY_HOME_KEY, null))
            for (secret in
                listOf(
                    "SECRET-TOKEN-777",
                    "9998887776665",
                    "Private villa",
                    "secret-path",
                    "private",
                )) {
                assertFalse(secret in migrated, migrated)
            }
            val loaded = Json.decodeFromString<Household>(migrated)
            val copied = loaded.places.single()
            assertNull(copied.account)
            assertNull(copied.billId)
            assertEquals("", copied.name)
            assertEquals(IntegrationSettings(), copied.integrations)
            assertEquals(SyncStatus.EXPIRED, copied.feed.status)
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun malformedLegacyStaysUntouchedAndNoFileIsWritten() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            legacy.put(LEGACY_HOME_KEY, "{not json")
            assertFailsWith<Exception> { DesktopStateStore(legacy, directory).read() }
            assertEquals("{not json", legacy.get(LEGACY_HOME_KEY, null))
            assertFalse(Files.exists(directory.resolve("state-v1.json")))
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun failedMigrationKeepsLegacyPreferencesForARetry() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            val payload = Json.encodeToString(Household(language = Language.TR))
            legacy.put(LEGACY_HOME_KEY, payload)
            // The state path is occupied by a regular file, so the migration write fails.
            val blocker = directory.resolve("not-a-dir")
            Files.writeString(blocker, "occupied")
            val blocked = DesktopStateStore(legacy, blocker)
            assertFailsWith<Exception> { blocked.read() }
            // Nothing was lost: the Preferences entry survives and a later read migrates it.
            assertEquals(payload, legacy.get(LEGACY_HOME_KEY, null))
            Files.delete(blocker)
            val recovered = DesktopStateStore(legacy, blocker)
            assertEquals(payload, recovered.read())
            assertNull(legacy.get(LEGACY_HOME_KEY, null))
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun corruptFileNeverFallsBackToAStaleLegacyValue() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            legacy.put(LEGACY_HOME_KEY, "stale-legacy")
            directory.resolve("state-v1.json").writeText("{corrupt")
            assertFailsWith<Exception> { DesktopStateStore(legacy, directory).read() }
            assertEquals("stale-legacy", legacy.get(LEGACY_HOME_KEY, null))
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun unsupportedVersionFailsLoudlyWithoutLegacyFallback() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            legacy.put(LEGACY_HOME_KEY, "stale-legacy")
            directory.resolve("state-v1.json").writeText("""{"version":99,"payload":"newer"}""")
            assertFailsWith<IllegalArgumentException> {
                DesktopStateStore(legacy, directory).read()
            }
            assertEquals("stale-legacy", legacy.get(LEGACY_HOME_KEY, null))
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun repeatedWritesReplaceTheFileWithoutLeavingTemporaryCopies() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            withStore(legacy, directory) {
                it.write("first")
                it.write("second")
                assertEquals("second", it.read())
                Files.list(directory).use { list ->
                    assertEquals(
                        0L,
                        list.filter { entry -> ".tmp" in entry.fileName.toString() }.count(),
                    )
                }
            }
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun failedReplacementPreservesThePreviousFile() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            val store = DesktopStateStore(legacy, directory)
            store.write("old-payload")
            assertEquals("old-payload", store.read())
            if (!Files.getFileStore(directory).supportsFileAttributeView("posix")) {
                // Directory write permissions cannot be revoked on this file system.
                return
            }
            val permissions = Files.getPosixFilePermissions(directory)
            try {
                Files.setPosixFilePermissions(
                    directory,
                    PosixFilePermissions.fromString("r-xr-xr-x"),
                )
                assertFailsWith<Exception> { store.write("new-payload") }
            } finally {
                Files.setPosixFilePermissions(directory, permissions)
            }
            assertEquals("old-payload", store.read())
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun absentStorageWithNoLegacyIsAFirstRun() {
        val directory = createTempDirectory("azarakhsh-state-test")
        val legacy =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-state").apply { clear() }
        try {
            withStore(legacy, directory) {
                assertNull(it.read())
                assertTrue(legacy.keys().isEmpty())
            }
        } finally {
            legacy.removeNode()
            directory.toFile().deleteRecursively()
        }
    }
}
