@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.flypatang.khata.ui.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.BuildConfig
import io.github.flypatang.khata.core.csv.CsvImportResult
import io.github.flypatang.khata.core.csv.TransactionCsv
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.DropdownField
import io.github.flypatang.khata.ui.components.SectionHeader
import io.github.flypatang.khata.ui.khataViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val CSV_EXPORT_NAME = "khata-transactions.csv"
private val CSV_IMPORT_TYPES = arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "*/*")
private const val MAX_IMPORT_BYTES = 20 * 1024 * 1024

data class SettingsUiState(
    val settings: Settings = Settings(),
    val status: String = "",
    val pendingImport: CsvImportResult? = null,
)

class SettingsViewModel(
    private val repository: Repository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val status = MutableStateFlow("")
    private val pendingImport = MutableStateFlow<CsvImportResult?>(null)

    val uiState: StateFlow<SettingsUiState> =
        combine(settingsStore.settings, status, pendingImport) { settings, text, pending ->
            SettingsUiState(settings, text, pending)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    /** Changing the decimal places re-scales existing amounts, so the currency dialog warns when true. */
    val hasTransactions: StateFlow<Boolean> =
        repository.transactions.map { it.isNotEmpty() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setAppLock(on: Boolean) {
        viewModelScope.launch { settingsStore.update { it.copy(appLock = on) } }
    }

    fun setCurrency(symbol: String, fractionDigits: Int) {
        viewModelScope.launch {
            settingsStore.update { it.copy(currencySymbol = symbol.trim(), fractionDigits = fractionDigits) }
        }
    }

    fun export(uri: Uri, resolver: ContentResolver) {
        viewModelScope.launch {
            status.value = "Exporting..."
            try {
                val fractionDigits = settingsStore.settings.first().fractionDigits
                val snapshot = repository.exportSnapshot("")
                val written = withContext(Dispatchers.IO) {
                    val text = TransactionCsv.export(snapshot, fractionDigits)
                    val out = resolver.openOutputStream(uri) ?: return@withContext false
                    out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    true
                }
                status.value = if (written) {
                    "Exported ${snapshot.transactions.size} transactions."
                } else {
                    "Could not open the chosen file for writing."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.value = "Export failed."
            }
        }
    }

    /** Reads and parses the file; the result waits in [SettingsUiState.pendingImport] for confirmation. */
    fun readImport(uri: Uri, resolver: ContentResolver) {
        viewModelScope.launch {
            status.value = ""
            try {
                val fractionDigits = settingsStore.settings.first().fractionDigits
                val result = withContext(Dispatchers.IO) {
                    val text = readCapped(resolver, uri) ?: return@withContext null
                    TransactionCsv.parse(text, fractionDigits)
                }
                if (result == null) {
                    status.value = "Could not read the file, or it is larger than 20 MiB."
                } else {
                    pendingImport.value = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.value = "Could not read the file."
            }
        }
    }

    fun confirmImport() {
        val pending = pendingImport.value ?: return
        pendingImport.value = null
        status.value = "Importing..."
        viewModelScope.launch {
            try {
                val added = repository.importCsv(pending.rows)
                status.value = "Imported $added transactions."
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                status.value = "Import failed: ${e.message}"
            } catch (e: Exception) {
                status.value = "Import failed."
            }
        }
    }

    fun dismissImport() {
        pendingImport.value = null
    }

    /** Null when the file cannot be opened or is larger than [MAX_IMPORT_BYTES]. */
    private fun readCapped(resolver: ContentResolver, uri: Uri): String? {
        val input = resolver.openInputStream(uri) ?: return null
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                if (out.size() + n > MAX_IMPORT_BYTES) return null
                out.write(buffer, 0, n)
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}

@Composable
fun SettingsScreen(onOpen: (String) -> Unit) {
    val vm = khataViewModel { SettingsViewModel(it.repository, it.settingsStore) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    val hasTransactions by vm.hasTransactions.collectAsStateWithLifecycle()
    var showCurrency by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) vm.export(uri, context.contentResolver)
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) vm.readImport(uri, context.contentResolver)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        Text(
            "Settings",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
        )

        SectionHeader("Manage")
        SettingsRow("Accounts", onClick = { onOpen("settings/accounts") })
        SettingsRow("Categories", onClick = { onOpen("settings/categories") })
        SettingsRow("Recurring transactions", onClick = { onOpen("settings/recurring") })

        SectionHeader("Backup")
        SettingsRow(
            headline = "Backup & restore",
            supporting = formatLastBackup(settings.lastBackupAt, settings.lastBackupMessage),
            onClick = { onOpen("settings/backup") },
        )

        SectionHeader("Currency")
        SettingsRow(
            headline = "Currency",
            supporting = "${settings.currencySymbol}, ${settings.fractionDigits} decimal places",
            onClick = { showCurrency = true },
        )

        SectionHeader("Security")
        SettingsRow(
            headline = "App lock",
            supporting = "Ask for fingerprint, face or screen lock when opening Khata",
            onClick = { vm.setAppLock(!settings.appLock) },
            trailing = { Switch(checked = settings.appLock, onCheckedChange = { vm.setAppLock(it) }) },
        )

        SectionHeader("Data")
        SettingsRow(
            headline = "Export transactions as CSV",
            supporting = "CSV exports are not encrypted.",
            onClick = { exportLauncher.launch(CSV_EXPORT_NAME) },
        )
        SettingsRow(
            headline = "Import transactions from CSV",
            onClick = { importLauncher.launch(CSV_IMPORT_TYPES) },
        )
        if (state.status.isNotEmpty()) {
            Text(
                state.status,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        SectionHeader("About")
        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    "Khata keeps your data on this device. No account, no analytics, no ads, no " +
                        "crash reporting. The only network connection it makes is to the backup server " +
                        "you set up, and backups are encrypted with your passphrase before they leave the app.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }

    if (showCurrency) {
        CurrencyDialog(
            current = settings,
            hasTransactions = hasTransactions,
            onSave = { symbol, digits ->
                vm.setCurrency(symbol, digits)
                showCurrency = false
            },
            onDismiss = { showCurrency = false },
        )
    }

    state.pendingImport?.let { pending ->
        AlertDialog(
            onDismissRequest = { vm.dismissImport() },
            title = { Text("Import transactions") },
            text = {
                Column {
                    Text("${pending.rows.size} rows ready to import, ${pending.errors.size} rows skipped")
                    pending.errors.take(5).forEach { error ->
                        Text(error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.confirmImport() }, enabled = pending.rows.isNotEmpty()) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissImport() }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SettingsRow(
    headline: String,
    onClick: () -> Unit,
    supporting: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(headline) },
        supportingContent = if (supporting == null) null else ({ Text(supporting) }),
        trailingContent = trailing,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun CurrencyDialog(
    current: Settings,
    hasTransactions: Boolean,
    onSave: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var symbol by remember { mutableStateOf(current.currencySymbol) }
    var digits by remember { mutableStateOf(current.fractionDigits) }
    var confirmDigits by remember { mutableStateOf(false) }
    val trimmed = symbol.trim()
    val symbolOk = trimmed.isNotEmpty() && trimmed.length <= 4

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Currency") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text("Symbol") },
                    singleLine = true,
                    isError = !symbolOk,
                    supportingText = { if (!symbolOk) Text("Use 1 to 4 characters") },
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownField(
                    label = "Decimal places",
                    options = listOf(0, 2, 3),
                    selected = digits,
                    optionLabel = { it.toString() },
                    onSelected = { digits = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    "Changing decimal places does not convert amounts you have already entered.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = symbolOk,
                onClick = {
                    if (hasTransactions && digits != current.fractionDigits) {
                        confirmDigits = true
                    } else {
                        onSave(trimmed, digits)
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )

    if (confirmDigits) {
        ConfirmDialog(
            title = "Change decimal places?",
            text = "Existing amounts are not converted. An amount shown as 12.50 would become 1,250 " +
                "with no decimal places.",
            confirmLabel = "Change",
            onConfirm = {
                confirmDigits = false
                onSave(trimmed, digits)
            },
            onDismiss = { confirmDigits = false },
        )
    }
}
