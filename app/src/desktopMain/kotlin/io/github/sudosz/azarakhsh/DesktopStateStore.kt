package io.github.sudosz.azarakhsh

import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.prefs.Preferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val DESKTOP_STATE_VERSION = 1
internal const val LEGACY_HOME_KEY = "home"

@Serializable private data class StateEnvelope(val version: Int, val payload: String)

/**
 * Versioned, credential-free local state file replacing the single Preferences "home" entry, which
 * java.util.prefs caps at 8192 characters. Writes force the temporary file to disk and replace the
 * target atomically, with owner-only permissions where the file system supports them, so a reader
 * never observes a partial payload and an unsupported atomic move fails safely instead of falling
 * back to a non-atomic replacement.
 *
 * The legacy Preferences entry is decoded, validated and credential-scrubbed before it is migrated,
 * and removed only after the written file verifiably reads back; a malformed legacy value stays
 * untouched and no file is created. A corrupt or unsupported file fails loudly instead of falling
 * back to a stale legacy value.
 */
internal class DesktopStateStore(
    private val legacy: Preferences = Preferences.userRoot().node("io/github/sudosz/azarakhsh"),
    private val directory: Path = Path.of(System.getProperty("user.home"), ".azarakhsh"),
) {
    private val file = directory.resolve("state-v1.json")

    fun read(): String? {
        val current = readFileOrAbsent()
        if (current != null) return current
        val legacyRaw = legacy.get(LEGACY_HOME_KEY, null) ?: return null
        val sanitized = sanitizedHouseholdJson(legacyRaw)
        writeFile(sanitized)
        if (readFileOrAbsent() != sanitized) {
            throw IllegalStateException("state file readback verification failed")
        }
        legacy.remove(LEGACY_HOME_KEY)
        return sanitized
    }

    fun write(value: String) = writeFile(value)

    /**
     * Returns null only when the file is absent; every other read problem (permissions, corrupt or
     * unsupported content) throws, so an I/O failure is never misclassified as a first run.
     */
    private fun readFileOrAbsent(): String? =
        try {
            val raw = Files.readString(file)
            val envelope = Json.decodeFromString<StateEnvelope>(raw)
            require(envelope.version == DESKTOP_STATE_VERSION) {
                "unsupported state file version ${envelope.version}"
            }
            envelope.payload
        } catch (_: NoSuchFileException) {
            null
        }

    private fun writeFile(value: String) {
        Files.createDirectories(directory)
        val envelope = Json.encodeToString(StateEnvelope(DESKTOP_STATE_VERSION, value))
        val temp = Files.createTempFile(directory, "state-v1", ".tmp")
        try {
            Files.writeString(temp, envelope, StandardCharsets.UTF_8)
            // Owner-only permissions before the move, where POSIX permissions are supported, so
            // the durable file never becomes readable by others.
            runCatching {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"))
            }
            FileChannel.open(temp, StandardOpenOption.WRITE).use { it.force(true) }
            Files.move(
                temp,
                file,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
