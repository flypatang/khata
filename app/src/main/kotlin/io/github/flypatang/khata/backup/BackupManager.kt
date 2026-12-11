package io.github.flypatang.khata.backup

import android.content.Context
import android.net.Uri
import io.github.flypatang.khata.BuildConfig
import io.github.flypatang.khata.core.backup.BackupCodec
import io.github.flypatang.khata.core.backup.BackupFormatException
import io.github.flypatang.khata.core.backup.BackupRunner
import io.github.flypatang.khata.core.backup.BackupTarget
import io.github.flypatang.khata.core.backup.BackupTargetException
import io.github.flypatang.khata.core.backup.WebDavTarget
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.SecretStore
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * [retriable] is true only when a destination failed while talking to it (a transport or provider
 * error). Configuration problems (no passphrase, no destination, a refused WebDAV address) are not.
 */
data class BackupReport(val ok: Boolean, val message: String, val retriable: Boolean = false)

class BackupManager(
    context: Context,
    private val repository: Repository,
    private val settingsStore: SettingsStore,
    private val secretStore: SecretStore,
) {
    private val appContext = context.applicationContext

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** One configured destination. A WebDAV URL that fails the policy has a null target and an error. */
    private class Destination(val label: String, val target: BackupTarget?, val error: String?)

    private fun destinations(settings: Settings): List<Destination> {
        val list = mutableListOf<Destination>()
        if (settings.folderUri.isNotBlank()) {
            list += Destination("Folder", SafFolderTarget(appContext, Uri.parse(settings.folderUri)), null)
        }
        if (settings.webDavUrl.isNotBlank()) {
            // The constructor applies WebDavUrlPolicy and throws when the address is refused.
            list += try {
                val password = secretStore.get(SecretStore.WEBDAV_PASSWORD) ?: ""
                Destination(
                    "WebDAV",
                    WebDavTarget(client, settings.webDavUrl, settings.webDavUser, password, settings.allowInsecureLan),
                    null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A bad address must not stop the other destinations.
                Destination("WebDAV", null, e.message ?: "The WebDAV address is not allowed")
            }
        }
        return list
    }

    /** The targets switched on in settings, each with a label ("Folder", "WebDAV"). The WebDAV
     *  URL is checked with WebDavUrlPolicy first. */
    suspend fun targets(): List<Pair<String, BackupTarget>> = withContext(Dispatchers.IO) {
        destinations(settingsStore.settings.first())
            .mapNotNull { d -> d.target?.let { d.label to it } }
    }

    /** Materialises recurring transactions, exports one snapshot and sends it to every target
     *  with BackupRunner. Records lastBackupAt / lastBackupOk / lastBackupMessage. Never throws. */
    suspend fun backupNow(): BackupReport = try {
        withContext(Dispatchers.IO) { runBackup() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val report = BackupReport(false, "Backup failed: unexpected error")
        try {
            withContext(Dispatchers.IO) { recordResult(report, now = null) }
        } catch (recordError: CancellationException) {
            throw recordError
        } catch (recordError: Exception) {
            // Settings could not be written; the report still goes back to the caller.
        }
        report
    }

    private suspend fun runBackup(): BackupReport {
        val now = System.currentTimeMillis()
        val settings = settingsStore.settings.first()

        val passphrase = secretStore.get(SecretStore.BACKUP_PASSPHRASE)
        if (passphrase.isNullOrEmpty()) {
            return failed("Set a backup passphrase first", now)
        }

        val destinations = destinations(settings)
        if (destinations.isEmpty()) {
            return failed("No backup destination is set", now)
        }

        repository.materialiseRecurring(LocalDate.now().toEpochDay())
        val snapshot = repository.exportSnapshot(BuildConfig.VERSION_NAME)

        val parts = mutableListOf<String>()
        var anySucceeded = false
        var allSucceeded = true
        var anyTransportFailure = false
        val chars = passphrase.toCharArray()
        try {
            for (d in destinations) {
                val target = d.target
                if (target == null) {
                    // Configuration failure: retrying the same settings cannot help.
                    parts += "${d.label}: failed — ${d.error}"
                    allSucceeded = false
                    continue
                }
                try {
                    val outcome = BackupRunner.run(target, snapshot, chars, settings.backupKeep, now)
                    parts += "${d.label}: saved ${outcome.fileName}"
                    anySucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    parts += "${d.label}: failed — ${reasonFor(e)}"
                    allSucceeded = false
                    anyTransportFailure = true
                }
            }
        } finally {
            chars.fill('\u0000')
        }

        val report = BackupReport(allSucceeded, parts.joinToString(" · "), retriable = anyTransportFailure)
        recordResult(report, now = if (anySucceeded) now else null)
        return report
    }

    private suspend fun failed(message: String, now: Long): BackupReport {
        val report = BackupReport(false, message)
        recordResult(report, now = null)
        return report
    }

    /** Saves the outcome. [now] is written to lastBackupAt only when a copy was saved. */
    private suspend fun recordResult(report: BackupReport, now: Long?) {
        settingsStore.update { s ->
            s.copy(
                lastBackupAt = now ?: s.lastBackupAt,
                lastBackupOk = report.ok,
                lastBackupMessage = report.message,
            )
        }
    }

    private fun reasonFor(e: Exception): String = when (e) {
        is BackupTargetException, is BackupFormatException -> e.message ?: "failed"
        else -> "unexpected error"
    }

    /** Newest first, backup names only. */
    suspend fun listBackups(target: BackupTarget): List<String> = withContext(Dispatchers.IO) {
        target.list().filter { BackupCodec.isBackupFileName(it) }.sortedDescending()
    }

    /** Downloads, decrypts with [passphrase] and replaces the database. Throws on failure. */
    suspend fun restore(target: BackupTarget, name: String, passphrase: CharArray) = withContext(Dispatchers.IO) {
        val bytes = target.download(name)
        val snapshot = BackupCodec.decode(bytes, passphrase)
        repository.restoreSnapshot(snapshot)
    }

    /** Restores from a single file the user picked with the system file picker. */
    suspend fun restoreFromUri(uri: Uri, passphrase: CharArray) = withContext(Dispatchers.IO) {
        val bytes = readCapped(uri)
        val snapshot = BackupCodec.decode(bytes, passphrase)
        repository.restoreSnapshot(snapshot)
    }

    private fun readCapped(uri: Uri): ByteArray {
        val stream = appContext.contentResolver.openInputStream(uri)
            ?: throw BackupTargetException("Could not open the chosen file")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                // Stop as soon as the cap is passed, before more of the file is buffered.
                if (total > BackupCodec.MAX_BACKUP_BYTES) {
                    throw BackupFormatException("The file is too large to be a Khata backup")
                }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
