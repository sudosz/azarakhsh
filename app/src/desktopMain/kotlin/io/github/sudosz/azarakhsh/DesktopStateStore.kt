package io.github.sudosz.azarakhsh

import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.prefs.Preferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val DESKTOP_STATE_VERSION = 1
internal const val LEGACY_HOME_KEY = "home"

@Serializable
private data class StateEnvelope(val version: Int, val payload: String)

/**
 * Versioned, credential-free local state file replacing the single Preferences "home" entry, which
 * java.util.prefs caps at 8192 bytes. Writes replace the file atomically (temp file plus rename in
 * the same directory), so a reader never observes a partial payload. The legacy Preferences entry
 * is migrated once and removed only after the file is written, so a failed migration is retried
 * without losing the Preferences data. A corrupt or unsupported file fails loudly instead of
 * falling back to a stale legacy value.
 */
internal class DesktopStateStore(
    private val legacy: Preferences = Preferences.userRoot().node("io/github/sudosz/azarakhsh"),
    private val directory: Path = Path.of(System.getProperty("user.home"), ".azarakhsh"),
) {
    private val file = directory.resolve("state-v1.json")

    fun read(): String? {
        val current = readFile()
        if (current != null) return current
        val migrated = legacy.get(LEGACY_HOME_KEY, null) ?: return null
        writeFile(migrated)
        legacy.remove(LEGACY_HOME_KEY)
        return migrated
    }

    fun write(value: String) = writeFile(value)

    private fun readFile(): String? {
        if (!Files.exists(file)) return null
        val raw = Files.readString(file)
        val envelope = Json.decodeFromString<StateEnvelope>(raw)
        require(envelope.version == DESKTOP_STATE_VERSION) {
            "unsupported state file version ${envelope.version}"
        }
        return envelope.payload
    }

    private fun writeFile(value: String) {
        Files.createDirectories(directory)
        val envelope = Json.encodeToString(StateEnvelope(DESKTOP_STATE_VERSION, value))
        val temp = Files.createTempFile(directory, "state-v1", ".tmp")
        try {
            Files.writeString(temp, envelope, StandardCharsets.UTF_8)
            try {
                Files.move(
                    temp,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
