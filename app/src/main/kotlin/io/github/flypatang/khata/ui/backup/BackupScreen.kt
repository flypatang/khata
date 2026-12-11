package io.github.flypatang.khata.ui.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.SectionHeader
import io.github.flypatang.khata.ui.components.SubScreen
import io.github.flypatang.khata.ui.khataViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAILBOX_URL = "https://dav.mailbox.org/servlet/webdav.infostore/"
private const val MAILBOX_HINT = "Add the path of a Drive folder after it, and use your mailbox.org " +
    "e-mail address and password (or an app password if you use 2FA)."
private const val SAFE_HTTP_WARNING = "Only for a server on your home network. Backup files are still " +
    "encrypted, but your WebDAV password is sent unprotected."
private const val PASSPHRASE_NOTE = "Backups are encrypted with this passphrase. If you forget it, your " +
    "backups cannot be read by anyone, including you. Write it down somewhere safe."

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())
private val TREE_GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

@Composable
fun BackupScreen(onBack: () -> Unit) {
    val vm: BackupViewModel = khataViewModel { BackupViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var showPassphraseDialog by remember { mutableStateOf(false) }
    // Lives here, not in the dialog, so a failed restore keeps what was typed.
    var restorePassphrase by remember { mutableStateOf("") }

    LaunchedEffect(state.restore == null) {
        if (state.restore == null) restorePassphrase = ""
    }

    SubScreen("Backup & restore", onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            SectionHeader("Passphrase")
            PassphraseSection(state = state, onChange = { showPassphraseDialog = true })

            HorizontalDivider()
            SectionHeader("Schedule")
            ScheduleSection(vm = vm, settings = settings, state = state)

            HorizontalDivider()
            SectionHeader("Folder on this device")
            FolderSection(vm = vm, settings = settings)

            HorizontalDivider()
            SectionHeader("WebDAV (mailbox.org Drive, Nextcloud, or your PC)")
            WebDavSection(vm = vm, settings = settings, state = state)

            HorizontalDivider()
            SectionHeader("Actions")
            ActionsSection(vm = vm, settings = settings, state = state)

            HorizontalDivider()
            SectionHeader("Restore")
            RestoreSection(vm = vm, state = state)
        }
    }

    if (showPassphraseDialog) {
        PassphraseDialog(
            changing = state.hasPassphrase,
            onSave = {
                vm.savePassphrase(it)
                showPassphraseDialog = false
            },
            onDismiss = { showPassphraseDialog = false },
        )
    }

    RestoreDialogs(
        vm = vm,
        state = state,
        passphrase = restorePassphrase,
        onPassphraseChange = { restorePassphrase = it },
    )
}

@Composable
private fun PassphraseSection(state: BackupUiState, onChange: () -> Unit) {
    Text(
        if (state.hasPassphrase) "A passphrase is set" else "No passphrase yet",
        style = MaterialTheme.typography.bodyLarge,
    )
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                PASSPHRASE_NOTE,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
    Button(onClick = onChange) {
        Text(if (state.hasPassphrase) "Change passphrase" else "Set passphrase")
    }
}

@Composable
private fun PassphraseDialog(changing: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val tooShort = first.isNotEmpty() && first.length < MIN_PASSPHRASE_LENGTH
    val mismatch = second.isNotEmpty() && second != first
    val valid = first.length >= MIN_PASSPHRASE_LENGTH && first == second

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (changing) "Change passphrase" else "Set passphrase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (changing) {
                        "Changing the passphrase only affects future backups. Existing backups still " +
                            "need the passphrase they were made with."
                    } else {
                        "This passphrase encrypts every backup."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = first,
                    onValueChange = { first = it },
                    label = { Text("Passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = tooShort,
                    supportingText = { Text("At least $MIN_PASSPHRASE_LENGTH characters") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = second,
                    onValueChange = { second = it },
                    label = { Text("Type it again") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = mismatch,
                    supportingText = { if (mismatch) Text("The passphrases do not match") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(first) }, enabled = valid) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ScheduleSection(vm: BackupViewModel, settings: Settings, state: BackupUiState) {
    val context = LocalContext.current
    val blockReason = backupBlockReason(state.hasPassphrase, settings)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Back up automatically", style = MaterialTheme.typography.bodyLarge)
            if (!settings.backupEnabled) {
                blockReason?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Switch(
            checked = settings.backupEnabled,
            onCheckedChange = { vm.setBackupEnabled(context, it) },
            enabled = settings.backupEnabled || blockReason == null,
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = settings.backupIntervalHours == 24,
            onClick = { vm.setInterval(context, 24) },
            label = { Text("Daily") },
        )
        FilterChip(
            selected = settings.backupIntervalHours == 168,
            onClick = { vm.setInterval(context, 168) },
            label = { Text("Weekly") },
        )
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        val n = settings.backupKeep
        Text(
            "Keep the last $n ${if (n == 1) "backup" else "backups"}",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { vm.setKeep(n - 1) }, enabled = n > 1) { Text("-") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { vm.setKeep(n + 1) }, enabled = n < 60) { Text("+") }
    }
}

@Composable
private fun FolderSection(vm: BackupViewModel, settings: Settings) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val kept = try {
                context.contentResolver.takePersistableUriPermission(uri, TREE_GRANT_FLAGS)
                true
            } catch (e: SecurityException) {
                false
            }
            if (kept) {
                val previous = settings.folderUri
                vm.setFolderUri(context, uri.toString())
                // Give back the permission for the folder that is no longer used.
                if (previous.isNotEmpty() && previous != uri.toString()) releaseTreeUri(context, previous)
            } else {
                vm.showStatus("Could not keep access to that folder. Try another one.")
            }
        }
    }

    Text(
        if (settings.folderUri.isEmpty()) "Not set" else "Folder: ${folderName(settings.folderUri)}",
        style = MaterialTheme.typography.bodyLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { picker.launch(null) }) { Text("Choose folder") }
        if (settings.folderUri.isNotEmpty()) {
            TextButton(onClick = {
                releaseTreeUri(context, settings.folderUri)
                vm.setFolderUri(context, "")
            }) { Text("Remove") }
        }
    }
    Text(
        "Tip: pick a folder that Syncthing or a similar tool syncs to your PC.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun WebDavSection(vm: BackupViewModel, settings: Settings, state: BackupUiState) {
    val context = LocalContext.current
    var url by rememberSaveable(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var user by rememberSaveable(settings.webDavUser) { mutableStateOf(settings.webDavUser) }
    var insecure by rememberSaveable(settings.allowInsecureLan) { mutableStateOf(settings.allowInsecureLan) }
    var showMailboxHint by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordEdited by remember { mutableStateOf(false) }

    // Clear the password field after a successful save; the stored value is never shown.
    LaunchedEffect(state.webDavSaves) {
        password = ""
        passwordEdited = false
    }

    val newPassword = if (passwordEdited) password else null

    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text("URL") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = user,
        onValueChange = { user = it },
        label = { Text("Username") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password,
        onValueChange = {
            password = it
            passwordEdited = true
        },
        label = { Text("Password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        placeholder = { if (state.hasWebDavPassword && !passwordEdited) Text("saved") },
        modifier = Modifier.fillMaxWidth(),
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Allow http on my own network", style = MaterialTheme.typography.bodyLarge)
            Text(SAFE_HTTP_WARNING, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = insecure, onCheckedChange = { insecure = it })
    }

    OutlinedButton(onClick = {
        url = MAILBOX_URL
        showMailboxHint = true
    }) { Text("Use mailbox.org") }
    if (showMailboxHint) {
        Text(MAILBOX_HINT, style = MaterialTheme.typography.bodySmall)
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { vm.saveWebDav(context, url, user, insecure, newPassword) },
            enabled = !state.testing,
        ) { Text("Save") }
        OutlinedButton(
            onClick = { vm.testWebDav(context, url, user, insecure, newPassword) },
            enabled = !state.testing,
        ) { Text("Save and test") }
        if (state.testing) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
    state.webDavMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun ActionsSection(vm: BackupViewModel, settings: Settings, state: BackupUiState) {
    Button(onClick = vm::backupNow, enabled = !state.busy) { Text("Back up now") }
    if (state.busy) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    if (settings.lastBackupAt > 0) {
        Text(
            "Last backup: ${formatBackupTime(settings.lastBackupAt)}",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    // Shown even before any copy was saved, so a first background failure is visible.
    if (settings.lastBackupMessage.isNotBlank()) {
        Text(
            settings.lastBackupMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = if (settings.lastBackupOk) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    } else if (settings.lastBackupAt == 0L) {
        Text("No backup yet.", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RestoreSection(vm: BackupViewModel, state: BackupUiState) {
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.beginRestoreFromFile(uri)
    }
    Text(
        "Restoring replaces everything currently in Khata with the backup.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(onClick = vm::beginRestoreFromDestination, enabled = !state.busy) {
        Text("Restore from a destination")
    }
    OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }, enabled = !state.busy) {
        Text("Restore from a file")
    }
}

@Composable
private fun RestoreDialogs(
    vm: BackupViewModel,
    state: BackupUiState,
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
) {
    val flow = state.restore ?: return
    when (flow.step) {
        RestoreStep.PickTarget -> AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Choose a destination") },
            text = {
                Column {
                    flow.targets.forEach { target ->
                        TextButton(onClick = { vm.chooseTarget(target) }) { Text(target.first) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )

        RestoreStep.PickBackup -> AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Choose a backup") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (flow.loading) {
                        CircularProgressIndicator()
                    } else if (flow.names.isEmpty() && flow.error == null) {
                        Text("No backups found in this destination.")
                    }
                    flow.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    if (!flow.loading) {
                        flow.names.forEach { name ->
                            TextButton(onClick = { vm.selectBackup(name) }) { Text(name) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )

        RestoreStep.Passphrase -> AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Enter the passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        flow.selectedName ?: "The chosen backup file",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = onPassphraseChange,
                        label = { Text("Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    flow.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = vm::proceedToConfirm, enabled = passphrase.isNotEmpty()) {
                    Text("Continue")
                }
            },
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )

        RestoreStep.Confirm -> if (passphrase.isEmpty()) {
            // The screen's copy of the passphrase is gone (for example after rotation): ask for it again
            // rather than restoring with nothing. This also keeps the confirm action unreachable when empty.
            LaunchedEffect(Unit) { vm.backToPassphrase() }
        } else {
            ConfirmDialog(
                title = "Replace all data?",
                text = "Everything currently in Khata will be replaced by this backup.",
                confirmLabel = "Restore",
                onConfirm = { vm.confirmRestore(passphrase.toCharArray()) },
                onDismiss = vm::backToPassphrase,
            )
        }

        RestoreStep.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Restoring") },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )
    }
}

private fun folderName(treeUri: String): String {
    val segment = Uri.parse(treeUri).lastPathSegment?.let { Uri.decode(it) }.orEmpty()
    return segment.substringAfter(':').ifBlank { segment }.ifBlank { "Selected folder" }
}

private fun releaseTreeUri(context: Context, treeUri: String) {
    try {
        context.contentResolver.releasePersistableUriPermission(Uri.parse(treeUri), TREE_GRANT_FLAGS)
    } catch (e: SecurityException) {
        // Already released or never persisted; nothing to undo.
    } catch (e: IllegalArgumentException) {
        // Not a persisted URI any more.
    }
}

private fun formatBackupTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
