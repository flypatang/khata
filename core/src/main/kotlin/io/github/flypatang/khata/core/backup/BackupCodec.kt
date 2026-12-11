package io.github.flypatang.khata.core.backup

import io.github.flypatang.khata.core.model.Snapshot
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Snapshot <-> encrypted backup bytes: JSON, then gzip, then [BackupCrypto]. */
object BackupCodec {
    const val EXTENSION = ".khata"

    /** The largest backup file a target will download. */
    const val MAX_BACKUP_BYTES = 128L * 1024 * 1024

    private const val MAX_UNCOMPRESSED_BYTES = 256L * 1024 * 1024
    private const val NAME_PREFIX = "khata-"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val FILE_NAME_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss")
        .withResolverStyle(ResolverStyle.STRICT)
    private val FILE_NAME_REGEX = Regex("khata-[0-9]{8}-[0-9]{6}\\.khata")

    fun encode(
        snapshot: Snapshot,
        passphrase: CharArray,
        iterations: Int = BackupCrypto.DEFAULT_ITERATIONS,
    ): ByteArray {
        val jsonBytes = json.encodeToString(Snapshot.serializer(), snapshot).toByteArray(Charsets.UTF_8)
        val gzipped = ByteArrayOutputStream().use { bytes ->
            GZIPOutputStream(bytes).use { it.write(jsonBytes) }
            bytes.toByteArray()
        }
        return BackupCrypto.encrypt(gzipped, passphrase, iterations)
    }

    /**
     * @throws BackupFormatException also when the JSON is malformed, the gunzipped size exceeds
     * 256 MiB, or snapshot.schemaVersion > Snapshot.CURRENT_SCHEMA_VERSION
     */
    fun decode(blob: ByteArray, passphrase: CharArray): Snapshot {
        val gzipped = BackupCrypto.decrypt(blob, passphrase)
        val jsonBytes = gunzip(gzipped)
        val snapshot = try {
            json.decodeFromString(Snapshot.serializer(), String(jsonBytes, Charsets.UTF_8))
        } catch (e: SerializationException) {
            throw BackupFormatException("Backup contents are not a valid snapshot", e)
        } catch (e: IllegalArgumentException) {
            throw BackupFormatException("Backup contents are not a valid snapshot", e)
        }
        if (snapshot.schemaVersion > Snapshot.CURRENT_SCHEMA_VERSION) {
            throw BackupFormatException(
                "Backup schema version ${snapshot.schemaVersion} is newer than this app supports " +
                    "(${Snapshot.CURRENT_SCHEMA_VERSION}); update Khata to restore it",
            )
        }
        return snapshot
    }

    /** "khata-20261211-193000.khata", in UTC, so names sort by time. */
    fun fileName(epochMillis: Long): String {
        val time = Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).format(FILE_NAME_TIME)
        return "khata-$time$EXTENSION"
    }

    /** True only for exactly the shape [fileName] produces, with a real calendar date and time. */
    fun isBackupFileName(name: String): Boolean = timestampOfName(name) != null

    /** Epoch millis (UTC) of the timestamp in a backup file name, or null when it is not one. */
    internal fun timestampOfName(name: String): Long? {
        if (!FILE_NAME_REGEX.matches(name)) return null
        val stamp = name.substring(NAME_PREFIX.length, NAME_PREFIX.length + 15)
        return try {
            LocalDateTime.parse(stamp, FILE_NAME_TIME).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: DateTimeParseException) {
            null
        }
    }

    private fun gunzip(bytes: ByteArray): ByteArray {
        try {
            GZIPInputStream(bytes.inputStream()).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size().toLong() + n > MAX_UNCOMPRESSED_BYTES) {
                        throw BackupFormatException("Backup contents are larger than 256 MiB")
                    }
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            }
        } catch (e: IOException) {
            throw BackupFormatException("Backup contents are not valid gzip data", e)
        }
    }
}
