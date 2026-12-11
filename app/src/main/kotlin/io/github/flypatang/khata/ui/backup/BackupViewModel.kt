package io.github.flypatang.khata.ui.backup

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.AppContainer
import io.github.flypatang.khata.backup.BackupScheduler
import io.github.flypatang.khata.core.backup.BackupCodec
import io.github.flypatang.khata.core.backup.BackupFormatException
import io.github.flypatang.khata.core.backup.BackupTarget
import io.github.flypatang.khata.core.backup.BackupTargetException
import io.github.flypatang.khata.core.backup.WebDavUrlPolicy
import io.github.flypatang.khata.core.backup.WrongPassphraseException
import io.github.flypatang.khata.data.SecretStore
import io.github.flypatang.khata.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val MIN_PASSPHRASE_LENGTH = 10

enum class RestoreStep { PickTarget, PickBackup, Passphrase, Confirm, Working }

/**
 * The restore flow. Either [chosen] + [selectedName] (a destination backup) or [fileUri] (a file
 * the user picked) identifies the backup. The passphrase is never held here; the screen keeps it.
 */
data class RestoreFlow(
    val step: RestoreStep,
    val targets: List<Pair<String, BackupTarget>> = emptyList(),
    val chosen: Pair<String, BackupTarget>? = null,
    val names: List<String> = emptyList(),
    val loading: Boolean = false,
    val selectedName: String? = null,
    val fileUri: Uri? = null,
    val error: String? = null,
)

data class BackupUiState(
    val busy: Boolean = false,
    val testing: Boolean = false,
    val status: String? = null,
    val hasPassphrase: Boolean = false,
    val hasWebDavPassword: Boolean = false,
    val webDavMessage: String? = null,
    /** Bumped after every successful WebDAV save so the screen can clear its password field. */
    val webDavSaves: Int = 0,
    val restore: RestoreFlow? = null,
)

/** Why automatic backups cannot be switched on, or null when they can. */
internal fun backupBlockReason(hasPassphrase: Boolean, settings: Settings): String? = when {
    !hasPassphrase -> "Set a passphrase first."
    settings.folderUri.isEmpty() && settings.webDavUrl.isEmpty() ->
        "Choose a folder or set up WebDAV first."
    else -> null
}

internal fun restoreErrorMessage(e: Throwable): String = when (e) {
    is WrongPassphraseException -> "Wrong passphrase, or the file is damaged."
    is BackupFormatException, is BackupTargetException -> e.message ?: "Restore failed."
    else -> "Restore failed."
}

/** Scheme, host and port of [url]. A WebDAV password may only be sent to the server it was saved for. */
internal fun webDavOrigin(url: String): String {
    val uri = Uri.parse(url)
    return "${uri.scheme.orEmpty().lowercase()}://${uri.host.orEmpty().lowercase()}:${uri.port}"
}

/** What saving the WebDAV fields did. */
private enum class WebDavSave { Refused, Saved, NeedsPassword }

class BackupViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<Settings> = container.settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state

    init {
        viewModelScope.launch { refreshSecretFlags() }
    }

    /**
     * Re-reads both secret flags from the store. A Keystore reset can wipe the other secret too,
     * so every secret write is followed by this.
     */
    private suspend fun refreshSecretFlags() {
        val (hasPassphrase, hasWebDavPassword) = withContext(Dispatchers.IO) {
            (container.secretStore.get(SecretStore.BACKUP_PASSPHRASE) != null) to
                (container.secretStore.get(SecretStore.WEBDAV_PASSWORD) != null)
        }
        _state.update { it.copy(hasPassphrase = hasPassphrase, hasWebDavPassword = hasWebDavPassword) }
    }

    fun showStatus(message: String) = setStatus(message)

    private fun setStatus(message: String?) = _state.update { it.copy(status = message) }

    /** Each new user action clears the previous message so a stale one does not linger. */
    private fun startAction() = setStatus(null)

    private fun updateRestore(transform: (RestoreFlow) -> RestoreFlow) =
        _state.update { s -> s.copy(restore = s.restore?.let(transform)) }

    /** Runs [block] on the view model scope. Cancellation is rethrown; other failures go to [onError]. */
    private fun launchSafely(
        onError: (Exception) -> Unit = { e -> setStatus(e.message ?: "Something went wrong.") },
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    /**
     * Applies [transform] to the stored settings and returns the result. Reschedules backups when
     * [context] is given (the schedule depends on the switch, the interval and the destinations).
     */
    private suspend fun updateSettings(context: Context?, transform: (Settings) -> Settings): Settings =
        withContext(Dispatchers.IO) {
            var updated: Settings? = null
            container.settingsStore.update { current -> transform(current).also { updated = it } }
            val result = checkNotNull(updated)
            if (context != null) BackupScheduler.apply(context.applicationContext, result)
            result
        }

    /** Turning automatic backups off is not optional once no destination is left. */
    private fun Settings.withDestinationGuard(): Settings =
        if (backupEnabled && folderUri.isEmpty() && webDavUrl.isEmpty()) copy(backupEnabled = false) else this

    private fun noteIfTurnedOff(wasOn: Boolean, now: Settings) {
        if (wasOn && !now.backupEnabled) {
            setStatus("Automatic backups were turned off because no destination is left.")
        }
    }

    // ---- Passphrase -------------------------------------------------------------------------

    fun savePassphrase(value: String) {
        startAction()
        launchSafely {
            withContext(Dispatchers.IO) { container.secretStore.put(SecretStore.BACKUP_PASSPHRASE, value) }
            refreshSecretFlags()
            setStatus("Passphrase saved.")
        }
    }

    // ---- Schedule ---------------------------------------------------------------------------

    fun setBackupEnabled(context: Context, enabled: Boolean) {
        startAction()
        if (enabled) {
            backupBlockReason(_state.value.hasPassphrase, settings.value)?.let {
                setStatus(it)
                return
            }
        }
        launchSafely { updateSettings(context) { it.copy(backupEnabled = enabled) } }
    }

    fun setInterval(context: Context, hours: Int) {
        startAction()
        launchSafely { updateSettings(context) { it.copy(backupIntervalHours = hours) } }
    }

    fun setKeep(keep: Int) {
        startAction()
        launchSafely { updateSettings(null) { it.copy(backupKeep = keep.coerceIn(1, 60)) } }
    }

    // ---- Folder destination -----------------------------------------------------------------

    /** Called after the persistable permission for [uri] has been taken (or released for ""). */
    fun setFolderUri(context: Context, uri: String) {
        startAction()
        val wasOn = settings.value.backupEnabled
        launchSafely {
            val now = updateSettings(context) { it.copy(folderUri = uri).withDestinationGuard() }
            noteIfTurnedOff(wasOn, now)
        }
    }

    // ---- WebDAV destination -----------------------------------------------------------------

    /** Validates and stores the WebDAV fields. [newPassword] null leaves the stored password alone. */
    fun saveWebDav(
        context: Context,
        url: String,
        user: String,
        allowInsecureLan: Boolean,
        newPassword: String?,
    ) {
        startAction()
        launchSafely(onError = ::webDavError) {
            saveWebDavSettings(context, url, user, allowInsecureLan, newPassword)
        }
    }

    /** Saves first (as [saveWebDav] does), then checks the connection to the WebDAV folder. */
    fun testWebDav(
        context: Context,
        url: String,
        user: String,
        allowInsecureLan: Boolean,
        newPassword: String?,
    ) {
        startAction()
        if (url.isBlank()) {
            _state.update { it.copy(webDavMessage = "Enter a WebDAV address first.") }
            return
        }
        _state.update { it.copy(testing = true, webDavMessage = null) }
        launchSafely(onError = { e ->
            _state.update { it.copy(testing = false, webDavMessage = e.message ?: "Connection failed.") }
        }) {
            when (saveWebDavSettings(context, url, user, allowInsecureLan, newPassword)) {
                WebDavSave.Saved -> {
                    val message = withContext(Dispatchers.IO) { checkWebDav() }
                    _state.update { it.copy(testing = false, webDavMessage = message) }
                }
                // Nothing to check yet: the message set by the save says what is missing.
                WebDavSave.Refused, WebDavSave.NeedsPassword -> _state.update { it.copy(testing = false) }
            }
        }
    }

    private fun webDavError(e: Exception) {
        _state.update { it.copy(webDavMessage = e.message ?: "Could not save.") }
    }

    /**
     * Stores the WebDAV fields. Refused when the URL fails the policy (nothing is stored then).
     * When the server changes and no new password is typed, the stored password is removed, so the
     * old password is never sent to the new server.
     */
    private suspend fun saveWebDavSettings(
        context: Context,
        url: String,
        user: String,
        allowInsecureLan: Boolean,
        newPassword: String?,
    ): WebDavSave {
        val trimmed = url.trim()
        val problem = if (trimmed.isEmpty()) null else WebDavUrlPolicy.validate(trimmed, allowInsecureLan)
        if (problem != null) {
            _state.update { it.copy(webDavMessage = problem) }
            return WebDavSave.Refused
        }
        val serverChanged = trimmed.isNotEmpty() && webDavOrigin(trimmed) != webDavOrigin(settings.value.webDavUrl)
        val needsPassword = serverChanged && newPassword.isNullOrEmpty()
        if (newPassword != null || needsPassword) {
            withContext(Dispatchers.IO) {
                container.secretStore.put(
                    SecretStore.WEBDAV_PASSWORD,
                    if (needsPassword) null else newPassword?.ifEmpty { null },
                )
            }
            refreshSecretFlags()
        }
        val wasOn = settings.value.backupEnabled
        val now = updateSettings(context) {
            it.copy(
                webDavUrl = trimmed,
                webDavUser = user.trim(),
                allowInsecureLan = allowInsecureLan,
            ).withDestinationGuard()
        }
        noteIfTurnedOff(wasOn, now)
        _state.update { s ->
            s.copy(
                webDavMessage = if (needsPassword) "Enter the password for the new server." else "Saved.",
                webDavSaves = s.webDavSaves + 1,
            )
        }
        return if (needsPassword) WebDavSave.NeedsPassword else WebDavSave.Saved
    }

    /** Runs on Dispatchers.IO. Returns the message to show. */
    private suspend fun checkWebDav(): String {
        val target = container.backupManager.targets().firstOrNull { it.first == "WebDAV" }?.second
            ?: return "WebDAV is not set up. Check the address."
        return try {
            target.prepare()
            val count = target.list().count { BackupCodec.isBackupFileName(it) }
            "Connected. $count backups found."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "Connection failed."
        }
    }

    // ---- Backup now -------------------------------------------------------------------------

    fun backupNow() {
        if (_state.value.busy) return
        startAction()
        if (!_state.value.hasPassphrase) {
            setStatus("Set a passphrase before backing up.")
            return
        }
        _state.update { it.copy(busy = true) }
        launchSafely(onError = { e ->
            _state.update { it.copy(busy = false, status = e.message ?: "Backup failed.") }
        }) {
            val report = withContext(Dispatchers.IO) { container.backupManager.backupNow() }
            _state.update { it.copy(busy = false, status = report.message) }
        }
    }

    // ---- Restore ----------------------------------------------------------------------------

    fun beginRestoreFromDestination() {
        startAction()
        launchSafely(onError = { e -> setStatus(e.message ?: "Could not read the destinations.") }) {
            val targets = withContext(Dispatchers.IO) { container.backupManager.targets() }
            when {
                targets.isEmpty() ->
                    setStatus("No destination is set up yet. Choose a folder or set up WebDAV first.")
                targets.size == 1 -> chooseTarget(targets.first(), targets)
                else -> _state.update {
                    it.copy(restore = RestoreFlow(step = RestoreStep.PickTarget, targets = targets))
                }
            }
        }
    }

    fun chooseTarget(target: Pair<String, BackupTarget>) {
        startAction()
        chooseTarget(target, _state.value.restore?.targets.orEmpty())
    }

    private fun chooseTarget(target: Pair<String, BackupTarget>, targets: List<Pair<String, BackupTarget>>) {
        _state.update {
            it.copy(
                restore = RestoreFlow(
                    step = RestoreStep.PickBackup,
                    targets = targets,
                    chosen = target,
                    loading = true,
                ),
            )
        }
        launchSafely(onError = { e ->
            updateRestore { it.copy(loading = false, error = e.message ?: "Could not list backups.") }
        }) {
            val names = withContext(Dispatchers.IO) { container.backupManager.listBackups(target.second) }
            updateRestore { it.copy(loading = false, names = names) }
        }
    }

    fun selectBackup(name: String) =
        updateRestore { it.copy(step = RestoreStep.Passphrase, selectedName = name, error = null) }

    fun beginRestoreFromFile(uri: Uri) {
        startAction()
        _state.update { it.copy(restore = RestoreFlow(step = RestoreStep.Passphrase, fileUri = uri)) }
    }

    fun proceedToConfirm() = updateRestore { it.copy(step = RestoreStep.Confirm, error = null) }

    fun backToPassphrase() = updateRestore { it.copy(step = RestoreStep.Passphrase) }

    fun cancelRestore() = _state.update { it.copy(restore = null) }

    /**
     * Restores the backup described by the current flow. [passphrase] is wiped when this returns.
     * On failure the flow goes back to the passphrase step with the message.
     */
    fun confirmRestore(passphrase: CharArray) {
        startAction()
        val flow = _state.value.restore
        if (flow == null || (flow.chosen == null && flow.fileUri == null)) {
            passphrase.fill(' ')
            return
        }
        _state.update { it.copy(busy = true, restore = flow.copy(step = RestoreStep.Working, error = null)) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val chosen = flow.chosen
                    if (chosen != null) {
                        container.backupManager.restore(chosen.second, checkNotNull(flow.selectedName), passphrase)
                    } else {
                        container.backupManager.restoreFromUri(checkNotNull(flow.fileUri), passphrase)
                    }
                }
                _state.update { it.copy(busy = false, restore = null, status = "Restore complete.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        busy = false,
                        restore = flow.copy(step = RestoreStep.Passphrase, error = restoreErrorMessage(e)),
                    )
                }
            } finally {
                passphrase.fill(' ')
            }
        }
    }
}
